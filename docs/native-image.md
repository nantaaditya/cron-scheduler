# GraalVM Native Image Guide

How to build, run and maintain the native (GraalVM) build of cron-scheduler. A native image starts faster and uses less memory than the JVM image, but it only contains what the build can see, so a few things work differently. Read [Why native needs extra care](#6-why-native-needs-extra-care) before changing configuration.

> Nothing in CI builds the native image. After a dependency upgrade, build it and run the [smoke check](#5-smoke-check) once. A broken hint shows up only at runtime, and the JVM test suite cannot see it.

## 1. Prerequisites

| What | Version | Notes |
|---|---|---|
| GraalVM Community | 25 (tested with `25.0.2`) | Must include `native-image`. With SDKMAN: `sdk install java 25.0.2-graalce` |
| Maven | the bundled `./mvnw` | No separate install |
| Memory | 8 GB free, more is better | The compile step is heavy. On Docker, give the VM at least 8 GB |
| PostgreSQL | 14 or newer (tested with 14) | Only to run the binary, not to build it |

Check the toolchain:

```shell
export JAVA_HOME=$HOME/.sdkman/candidates/java/25.0.2-graalce
$JAVA_HOME/bin/native-image --version
```

`JAVA_HOME` does not carry between shell sessions, so set it in the same shell that runs Maven. A regular JDK 25 (Temurin, Liberica) cannot build the native image.

## 2. Build locally

```shell
export JAVA_HOME=$HOME/.sdkman/candidates/java/25.0.2-graalce
./mvnw -B -ntp -Pnative -DskipTests clean package
```

The result is `target/cron-scheduler`, a single executable of about 165 MB for the machine you built on (a Mac build does not run in a Linux container). It takes 3 to 5 minutes.

The `native` profile (in `pom.xml`) does three things:

1. Runs Spring's AOT step (`process-aot`) with `--add-opens` for a few JDK packages. Spring Data walks the r2dbc-postgresql `Json` type into Netty classes and reflects on JDK internals, which fails without them. This only affects the build.
2. Compiles with `native-maven-plugin` (`compile-no-fork`, bound to `package`).
3. Passes `-H:+SharedArenaSupport`. Netty 4.2 frees direct buffers through a shared `Arena` on JDK 25, and without the flag the event-loop threads die with `UnsupportedFeatureError`.

To run only the AOT step, which is much faster than the full build and catches the first kind of failure:

```shell
./mvnw -B -ntp -Pnative -DskipTests compile spring-boot:process-aot
```

## 3. Run the binary

```shell
# a Postgres that matches the defaults in application.yml
docker run -d --name cron-scheduler-db -e POSTGRES_DB=cron_db \
  -e POSTGRES_USER=user -e POSTGRES_PASSWORD=password -p 5432:5432 postgres:14-alpine

./target/cron-scheduler
```

Same configuration as the JVM build: every setting is an environment variable with a default (see [ENVIRONMENT_VARIABLES.md](ENVIRONMENT_VARIABLES.md)). The API listens on `SERVER_PORT` (`8080`) and Actuator on `ACTUATOR_PORT` (`1100`).

Runtime flags go on the command line, and a native image has its own option names:

| JVM | Native |
|---|---|
| `-XX:MaxRAMPercentage=90` | `-XX:MaximumHeapSizePercent=90` |
| `-XX:+ExitOnOutOfMemoryError` | the same |

`-XX:MaxRAMPercentage` is rejected (`Could not find option 'MaxRAMPercentage'`) and the process exits before it starts. List the options the binary supports with `./target/cron-scheduler -XX:PrintFlags=`.

On macOS the log shows `Unable to load io.netty.resolver.dns.macos.MacOSDnsServerAddressStreamProvider`. It is harmless, the resolver falls back to the system defaults.

## 4. Build the container image

```shell
docker buildx build -f .docker/Dockerfile-GraalVM -t nantaaditya/cron-scheduler:0.0.1-gvm .
```

- The build runs inside Docker, from the sources. No local GraalVM is needed, but Docker needs 8 GB of memory and the build takes about 5 minutes.
- The builder is `ghcr.io/graalvm/native-image-community:25`, the runtime is `bellsoft/alpaquita-linux-base:glibc`, and the process runs as the non-root user `app` (uid 10001).
- `.docker/Dockerfile-GraalVM.dockerignore` is used for this build instead of the root `.dockerignore`, because this build needs the sources.
- Ports `8080` (API) and `1100` (Actuator) are exposed. The image has no `HEALTHCHECK`, so configure the liveness and readiness probes on the infrastructure side (`/actuator/health/liveness`, `/actuator/health/readiness` on `ACTUATOR_PORT`).
- Heap flags are in `NATIVE_OPTS`.

```shell
docker run --env-file .deployment/.env.local --name cron-scheduler-gvm \
  -p 8080:8080 -p 1100:1100 nantaaditya/cron-scheduler:0.0.1-gvm
```

## 5. Smoke check

Run this against the binary or the container after every dependency upgrade and every change to `NativeHints`. It covers what the JVM tests cannot: startup, resource loading, request validation, the Quartz job, the database write, and Actuator.

```shell
API=http://localhost:8080
ACT=http://localhost:1100

# 1. up
curl -s $ACT/actuator/health                         # {"groups":["liveness","readiness"],"status":"UP"}

# 2. create a client request (exercises JSON, validation and the database); note data.id
curl -s -X POST $API/api/client_request -H 'Content-Type: application/json' -d '{
  "clientName":"smoke","httpMethod":"POST","baseUrl":"http://127.0.0.1:18081",
  "apiPath":"/hook","pathParams":{},"queryParams":{"source":"smoke"},
  "headers":{"X-Custom":["1"]},"payload":{"msg":"hi","n":3},"timeoutInMillis":3000}'

# 3. schedule it every 3 seconds (exercises Quartz and the job)
curl -s -X POST $API/api/job_executor -H 'Content-Type: application/json' -d '{
  "clientId":"<data.id from step 2>","cronTriggerExpression":"0/3 * * * * ?",
  "enable":true,"jobName":"smoke-job"}'

# 4. wait ~10 s, then the run must be recorded as FINISH
curl -s "$API/api/job_history?page=0&size=3"

# 5. metrics
curl -s $ACT/actuator/prometheus | grep -c '^jvm_memory'
```

Something must listen on the `baseUrl` of step 2 and answer `200` to a `POST`, any request catcher will do (Python's `http.server` alone will not, it rejects `POST`). From a container, use `http://host.docker.internal:18081` instead of `127.0.0.1`. A healthy run shows `"status":"FINISH"` in step 4 and no `ERROR` in the application log other than the macOS resolver line.

Also check that Actuator is not served on the API port, and the other way around: `curl -s -o /dev/null -w '%{http_code}' $API/actuator/health` and `$ACT/api/job_history` must both return `404`.

## 6. Why native needs extra care

A native image is compiled ahead of time, and the compiler keeps only what it can prove is used. Anything found by name at runtime (a class name in a config value, a resource read from the classpath, a field set by reflection) is invisible to it unless a *hint* says so. The code that supplies those hints is `configuration/NativeHints`, registered from `QuartzConfiguration` with `@ImportRuntimeHints`.

`NativeHints` currently registers:

- **Resources**: `ddl.sql` (the schema applied on startup) and `quartz.properties`.
- **Classes created by name**: the Quartz thread pool, job store, instance-id generator and class-load helpers, which Quartz instantiates from the names in `cron.quartz.*`, and the two Bean Validation validators (`CronMustValidValidator`, `HttpMethodMustValidValidator`).

The Quartz job itself needs no hint: `QuartzConfiguration` hands Quartz the `WebClientJob` Spring bean instead of creating an instance by reflection and autowiring its fields afterwards, which leaves the fields null in a native image.

### Adding a hint

Add the resource or class to the lists in `NativeHints`, and add a case to `NativeHintsTest`. That test uses `RuntimeHintsPredicates`, so it fails on the JVM when a hint is missing, which is much faster than finding out from a 5 minute native build.

```java
private static final List<String> RESOURCES = List.of("ddl.sql", "quartz.properties", "my-new-file.json");
```

A hint covers the **default** configuration only. Setting `QUARTZ_THREAD_POOL_CLASS` or `QUARTZ_JOB_STORE_CLASS` to another class makes the native image fail at startup unless that class is registered too.

## 7. Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| Build stops in `process-aot` with `InaccessibleObjectException ... does not "opens java.lang"`, or `AotProcessingException ... io.netty.util.ResourceLeakDetector` | Spring Data reflects on JDK internals while scanning the r2dbc-postgresql `Json` type | The `--add-opens` list in the `native` profile. If a new package is named in the error, add it there |
| Startup fails: `Cannot read SQL script from class path resource [ddl.sql]` (or another `FileNotFoundException` for a classpath file) | The resource is not in the image | Add it to `RESOURCES` in `NativeHints` |
| A request returns `500` with `No default constructor found` or `NoSuchMethodException: ...<init>()` | A class created by name (validator, Quartz class) has no reflection hint | Add the class to `CREATED_BY_NAME` in `NativeHints` |
| Threads die with `UnsupportedFeatureError: Support for Arena.ofShared is not active` | Netty 4.2 on JDK 25 needs the shared arena | `-H:+SharedArenaSupport` build arg, already in the `native` profile |
| Jobs fire but nothing is written, `NullPointerException` in `WebClientJob` | An object created by reflection and autowired afterwards has null fields | Take it from the Spring context (see `QuartzConfiguration`, `createJobInstance`) |
| The process exits at once, `Could not find option 'MaxRAMPercentage'` | JVM option names used on a native image | Use `-XX:MaximumHeapSizePercent` (see section 3) |
| The Docker build is killed without a Java error (often exit code 137) | The builder ran out of memory | Give Docker 8 GB or more |
| The container works on Docker but cannot bind a port on Kubernetes | The port is below 1024 and the user is non-root | Keep `SERVER_PORT` and `ACTUATOR_PORT` at 1024 or higher |

The general method for a new failure: reproduce it with the binary, read the first stack trace (not the last), decide whether the missing piece is a resource, a class created by name, or a field set by reflection, and add a hint with a test.

## 8. Upgrading

After a Spring Boot, GraalVM or Netty upgrade:

1. `./mvnw -B -ntp clean verify` (JVM suite).
2. `./mvnw -B -ntp -Pnative -DskipTests clean package` with the GraalVM `JAVA_HOME`.
3. Run the [smoke check](#5-smoke-check) against the binary.
4. Build and run the container image the same way.

The problems in the troubleshooting table are the ones found while getting the native image to work on Spring Boot 4.2 and JDK 25, so a new upgrade can bring similar ones.
