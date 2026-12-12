# cron-scheduler

A reactive Spring Boot service that schedules and executes HTTP callbacks on a cron trigger, backed by Quartz for scheduling and WebFlux/R2DBC for a fully non-blocking pipeline.

---

## Table of Contents

- [Overview](#overview)
- [Architecture](#architecture)
- [Project Structure](#project-structure)
- [Features](#features)
- [API Reference](#api-reference)
- [Configuration](#configuration)
- [Local Development](#local-development)
- [Database](#database)

---

## Overview

`cron-scheduler` lets you register an HTTP request template (a **Client Request**) and a cron trigger (a **Job Executor**) that fires it. When the trigger runs, the service calls the configured endpoint via `WebClient`, records the outcome (`JobHistory` / `JobHistoryDetail`), and invokes a pluggable `NotificationCallback` on success or failure. Everything from the REST API to the job execution and database access is reactive (Project Reactor) — no blocking calls anywhere in the request or job path.

Secondary responsibilities:
- Cron-trigger lifecycle management (create/update/delete/enable/disable/instant-run) materialized into live Quartz triggers
- Execution history with retention-based purge
- Pluggable success/failure notification callbacks
- Trace/span-correlated logging across concurrent, decoupled job executions

**Runtime**: Spring Boot 4.2 · Java 25 · PostgreSQL (R2DBC)

---

## Architecture

```
                    ┌───────────────────────┐
   REST API  ─────► │  Controller layer     │  (ClientRequest / JobExecutor / JobHistory)
                    └──────────┬────────────┘
                               │
                    ┌──────────▼────────────┐
                    │  Service layer         │  validation, quartz scheduling, persistence
                    └──────────┬────────────┘
                               │
        ┌──────────────────────┼───────────────────────┐
        │                      │                        │
┌───────▼───────┐   ┌──────────▼──────────┐   ┌─────────▼─────────┐
│ Quartz Trigger │──►│ WebClientJob        │──►│ ReactorEventBus /  │
│ (cron_trigger) │   │ (Quartz Job)        │   │ Sinks.Many          │
└────────────────┘   └──────────┬──────────┘   └─────────┬─────────┘
                                 │                        │
                                 ▼                        ▼
                       ┌───────────────────────────────────────┐
                       │ WebClientJobListener                  │
                       │  queue per executor → createJobHistory │
                       │  → JobRequestCaller → handleResponse   │
                       └──────────┬──────────────────┬─────────┘
                                  │                  │
                          ┌───────▼──────┐   ┌────────▼─────────┐
                          │ R2DBC (Postgres)│ │ NotificationCallback│
                          │ job_history*    │ │ (pluggable bean)     │
                          └────────────────┘ └──────────────────────┘
```

### Job run flow

What happens from a Quartz trigger (or `_run`) to the stored result. Runs of one job executor go through the same queue; different executors run in parallel.

```mermaid
sequenceDiagram
    participant Q as Quartz (WebClientJob)
    participant Bus as ReactorEventBus
    participant L as WebClientJobListener
    participant K as KeyedSerialQueue
    participant DB as Postgres (R2DBC)
    participant C as JobRequestCaller
    participant T as Client endpoint
    participant N as NotificationCallback

    Q->>Bus: publish JobExecutionContext
    Bus->>L: event
    L->>K: enqueue(jobExecutorId, run)
    Note over K: waits until the previous run<br/>of this executor has finished
    K->>L: start run
    L->>DB: save job_history (STARTING), timeout DB_QUERY_TIME_OUT
    L->>C: prepare request (client, headers, timeout)
    L->>DB: save job_history (RUNNING)
    C->>T: HTTP call (shared pool, per-request timeout)
    alt 2xx response
        T-->>C: response
        L->>DB: save job_history (FINISH) + detail
        L->>N: notifySuccess
    else non-2xx, connection error or timeout
        T--xC: error
        L->>DB: save job_history (FAILED) + detail
        L->>N: notifyFailed
    end
    Note over L,DB: if a database write fails or times out, this run is logged and dropped<br/>and the queue and later runs continue
```

### Key design decisions

**Event-bus decoupling of the Quartz thread pool**
`WebClientJob` (the Quartz job) doesn't call the downstream endpoint directly — it publishes a `JobExecutionContext` onto a Reactor `Sinks.Many` event bus (`ReactorEventBus`). `WebClientJobListener` subscribes to that bus once at startup and drives the whole pipeline: create a `JobHistory` row → run the HTTP call with a timeout (`ReactorJobExecutor`) → persist the result (`JobHistoryDetail`) → invoke `NotificationCallback`. This keeps Quartz's own thread pool free of reactive/HTTP work.

**Quartz-owned scheduling, DB-backed source of truth**
`JobExecutor` entities are the source of truth; Quartz triggers are materialized from them on startup (`QuartzInitializerConfiguration`) and kept in sync on every create/update/delete/toggle via `JobExecutorServiceImpl` calling into `QuartzUtil`.

**Per-job trace correlation across thread hops**
`reqId` / `traceId` / `spanId` are carried through Reactor `Context` (`ReactorLogContext`) and re-synced into SLF4J `MDC` at every thread hop, so concurrent job executions — each running on its own reactive chain — don't cross-contaminate each other's log lines.

**One call at a time per job executor**
Runs of the same job executor wait in an in-memory queue (`KeyedSerialQueue`) and start in firing order, so a slow downstream call is never overlapped by the next trigger; different executors run in parallel. The queue is not bounded and is lost on restart, and a queued run gets its history row only when it starts.

**Resilient execution path**
Every downstream call runs under a per-execution timeout (`ReactorJobExecutor`): the client request's own `timeoutInMillis` when it is above `0`, otherwise `RESPONSE_TIME_OUT`. All jobs share one connection pool (`JobRequestCaller`). A non-2xx response, a connection error or a timeout is recorded as `FAILED`, still gets a `JobHistory`/`JobHistoryDetail` record, and triggers `notifyFailed`. Job history writes are bounded by `DB_QUERY_TIME_OUT`; if the database is down or stops responding, runs that start meanwhile are skipped (no call, no history row) and later runs work again once it is back.

---

## Project Structure

```
src/main/java/com/nantaaditya/cronscheduler/
├── configuration/   # Spring config: Quartz, Netty/WebClient, R2DBC, OpenAPI, observability
├── controller/      # REST controllers (ClientRequest, JobExecutor, JobHistory) + exception handler
├── entity/          # R2DBC entities (BaseEntity, ClientRequest, JobExecutor, JobHistory, JobHistoryDetail)
├── job/             # Quartz Job implementation (WebClientJob) that publishes to the event bus
├── listener/        # Quartz + Reactor listeners; WebClientJobListener drives the pipeline, JobRequestCaller sends the HTTP call
├── model/
│   ├── constant/     # Enums / constants (JobStatus, JobDataMapKey, exceptions)
│   ├── dto/          # Internal DTOs (EventContext, JobResponse, NotificationCallbackDTO)
│   ├── request/      # Inbound request DTOs (Create/Update *RequestDTO)
│   └── response/     # Outbound response DTOs + the Response<T> envelope
├── properties/       # @ConfigurationProperties classes (JobProperties, QuartzProperties)
├── repository/       # R2DBC repositories + custom repository implementations
├── service/          # Business logic (ClientRequestService, JobExecutorService, JobHistoryService, NotificationCallback)
├── util/             # Reactor/MDC helpers, per-key run queue, parameter guard, JSON helper, ID generation
└── validation/       # Custom bean-validation annotations (cron expression, HTTP method)
```

Tests mirror this structure under `src/test/java`, plus `src/test/resources` for ddl/fixtures.

---

## Features

### Client Request management

**`/api/client_request`**
CRUD for reusable HTTP request templates — HTTP method, base URL, path, path/query params, headers, JSON payload, and timeout. A Client Request is the reusable "what to call" half of a scheduled job.

### Job Executor management

**`/api/job_executor`**
CRUD for cron-triggered jobs bound to a Client Request. Includes an enable/disable toggle (`PUT /{id}/_toggle/{enable}`) and an on-demand instant run (`GET /{id}/_run`) that fires the job immediately, outside its cron schedule. An update can move a job executor to another client request, and a concurrent change is rejected with `409`.

### Job History

**`/api/job_history`**
Every execution is recorded (`job_history` + `job_history_detail`, including the request payload sent and the response captured), with a retention-based cleanup endpoint (`DELETE /?retentionDays=30`).

### Operational utilities

| Feature | Description |
|---|---|
| Pluggable notifications | Implement `NotificationCallback` and expose it as the `@Primary` bean to receive success/failure callbacks (email, Slack, webhook, etc.) |
| Resilience | Per-execution timeout (per client request or global) via `ReactorJobExecutor`; failed executions are recorded as `FAILED`, keep their history and notify instead of being dropped silently; the listener keeps working through database outages |
| Tracing-aware logging | B3 trace/span headers are propagated to the downstream HTTP call and mirrored into MDC (`ReactorLogContext`) for correlated logs across concurrent jobs |
| OpenAPI/Swagger UI | Interactive API docs out of the box |
| Actuator + Prometheus + tracing | Health, metrics, and distributed tracing endpoints out of the box |

### Extending notifications

Implement `NotificationCallback` and register it as the primary bean to plug in your own delivery channel:

```java
import com.nantaaditya.cronscheduler.model.dto.NotificationCallbackDTO;

@Service
@Primary
public class EmailNotificationCallback implements NotificationCallback {

  private final EmailService emailService;

  @Override
  public Mono<Boolean> notifySuccess(NotificationCallbackDTO notificationCallback) {
    return emailService.send(notificationCallback);
  }

  @Override
  public Mono<Boolean> notifyFailed(NotificationCallbackDTO notificationCallback) {
    return emailService.send(notificationCallback);
  }
}
```

---

## API Reference

Base path: `/api`. All responses are wrapped in `Response<T>` (`com.nantaaditya.cronscheduler.model.response.Response`), serialized with non-null fields only:

```json
{
  "success": true,
  "data": {}
}
```

**Response shapes**

| HTTP Status | `success` | Description |
|---|---|---|
| 200 | `true` | Request processed successfully — `data` is populated |
| 400 | `false` | Business validation failure (thrown as `InvalidParameterException`) — `errors` is a `field → [reasonCode]` map |
| 500 | — | Unexpected error — default Spring WebFlux error body, not the `Response` envelope |

Error shape example:
```json
{
  "success": false,
  "errors": {
    "clientName": ["AlreadyExists"]
  }
}
```

Interactive docs: `http://localhost:{SERVER_PORT}/swagger-ui.html`

---

### Quick start

```bash
# 1. a reusable request template
curl -s -X POST localhost:8080/api/client_request -H 'Content-Type: application/json' -d '{
  "clientName": "weather-alert-webhook", "httpMethod": "POST",
  "baseUrl": "https://api.example.com", "apiPath": "/v1/notify",
  "pathParams": {}, "queryParams": {}, "headers": {},
  "payload": { "message": "daily weather check" }, "timeoutInMillis": 5000 }'
# -> { "success": true, "data": { "id": "0h3x9k2qz0001", ... } }

# 2. a job that fires it every 5 minutes (use the id from step 1)
curl -s -X POST localhost:8080/api/job_executor -H 'Content-Type: application/json' -d '{
  "clientId": "0h3x9k2qz0001", "cronTriggerExpression": "0 */5 * * * ?",
  "enable": true, "jobName": "weather-alert-every-5-min" }'

# 3. run it now (JOB_ID is the jobExecutorId from step 2), then read the outcome
curl -s localhost:8080/api/job_executor/$JOB_ID/_run
curl -s 'localhost:8080/api/job_history?page=0&size=10'
```

### Endpoints

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/client_request` | Create a request template |
| PUT | `/api/client_request` | Update a template, looked up by `clientName` |
| GET | `/api/client_request` | List templates (`page`, `size`, default 10) |
| GET | `/api/client_request/{clientId}` | Fetch one template |
| DELETE | `/api/client_request/{clientId}` | Delete a template and its job executors |
| POST | `/api/job_executor` | Create and schedule a job |
| PUT | `/api/job_executor` | Update a job and re-sync its trigger |
| GET | `/api/job_executor` | List jobs (`page`, `size`, default **1**) |
| GET | `/api/job_executor/{id}` | Fetch one job |
| DELETE | `/api/job_executor/{id}` | Delete a job and unschedule it |
| PUT | `/api/job_executor/{id}/_toggle/{enable}` | Enable or disable a job |
| GET | `/api/job_executor/{id}/_run` | Run a job now |
| GET | `/api/job_history` | List runs (`page`, `size`, default 10) |
| DELETE | `/api/job_history?retentionDays=30` | Purge old history |

The fields, validation rules, every response code and the sequence flow of each endpoint are in
[docs/api-reference.md](docs/api-reference.md). The operational endpoints on `ACTUATOR_PORT`
(probes, Prometheus, Quartz) are in [docs/actuator.md](docs/actuator.md).

---

## Configuration

Everything is set through environment variables, and every variable has a default, so nothing is required to start locally. The full list (name, default, type, whether it is required, and what it does), the secrets, and the go-live checklist are in [docs/ENVIRONMENT_VARIABLES.md](docs/ENVIRONMENT_VARIABLES.md).

---

## Local Development

**Prerequisites**: JDK 25, Maven (or the bundled `./mvnw`), a running PostgreSQL instance (or Docker).

Every setting has a default, so the app runs locally with zero environment variables — schema is applied automatically from `src/main/resources/ddl.sql` on startup.

```shell
# start a local Postgres matching the application.yml defaults
docker run --name cron-scheduler-db -e POSTGRES_DB=cron_db \
  -e POSTGRES_USER=user -e POSTGRES_PASSWORD=password \
  -p 5432:5432 -d postgres:16

# run the app
./mvnw spring-boot:run

# run tests
./mvnw test
```

Once running:
- Swagger UI: `http://localhost:{SERVER_PORT}/swagger-ui.html` (default `8080`)
- Actuator: `http://localhost:{ACTUATOR_PORT}/actuator` (default `1100`, not served on the API port)

### Runtime ports

The API and Actuator listen on separate ports, so the API port can be published to clients while Actuator stays reachable only by the infrastructure.

```mermaid
flowchart LR
    Clients["API clients"] -->|"SERVER_PORT 8080<br/>REST API, Swagger UI"| App
    Infra["Kubernetes probes, Prometheus"] -->|"ACTUATOR_PORT 1100<br/>/actuator/health/liveness, /readiness, /prometheus"| App
    subgraph Container["cron-scheduler container (non-root, uid 10001)"]
        App["Spring Boot, two Netty servers"]
        Quartz["Quartz scheduler"]
        App --- Quartz
    end
    App -->|"R2DBC"| DB[("PostgreSQL")]
    Quartz -->|"scheduled HTTP call"| Target["Client endpoints"]
```

### Build & deploy image

Build Jar
```shell
./mvnw -B -ntp package -DskipTests
```

Build Image
```shell
docker build -f .docker/Dockerfile -t nantaaditya/cron-scheduler:0.0.1 .
```

Run Image
```shell
docker run --env-file .deployment/.env.local --name cron-scheduler -p 8080:8080 -p 1100:1100 -m512m nantaaditya/cron-scheduler:0.0.1
```

About the image:
- **Base**: BellSoft Liberica JRE 25 on Alpaquita (`jre-25-slim-musl`), `amd64` and `arm64`. The build fails when the JDK is older than 25.0.5.1 (CVE-2026-114938, "Java4Shell").
- **Non-root**: runs as uid `10001`. The code is read-only for that user, only `/app/logs` is writable.
- **Layered jar**: dependencies and application code are separate layers, so a release that changes only the code pushes a few hundred KB.
- **Heap**: a share of the container limit, not a fixed size. `JAVA_OPTS` holds the defaults (`-XX:MaxRAMPercentage=90 -XX:+ExitOnOutOfMemoryError -XX:-UsePerfData --enable-native-access=ALL-UNNAMED`). Set `JAVA_OPTS_EXTRA` to add flags, or replace `JAVA_OPTS` to change the defaults. Always run with a memory limit (`-m`), the percentage is of that limit.
- **Ports**: `EXPOSE 8080 1100`, the API on `SERVER_PORT` and Actuator on `ACTUATOR_PORT`. Both are above 1023, so the non-root user can bind them on Kubernetes too.
- **No `HEALTHCHECK` in the image**: health probing belongs to the infrastructure. Point the liveness probe at `http://<host>:{ACTUATOR_PORT}/actuator/health/liveness` and the readiness probe at `.../actuator/health/readiness`.
- **OS patches**: the slim base has no package manager, so patches arrive with a rebuilt base image. The release workflow builds with `pull: true` and no layer cache to pick it up.

### Build & deploy GraalVM image

A native executable: no JVM in the image, faster startup and a smaller memory footprint, at the cost of a 5 minute build. The build runs inside Docker from the sources, so give Docker at least 8 GB of memory.

For building and running it locally, the smoke check and troubleshooting, see the [GraalVM native image guide](docs/native-image.md).

Build Image
```shell
docker buildx build -f .docker/Dockerfile-GraalVM -t nantaaditya/cron-scheduler:0.0.1-gvm .
```

Run Image
```shell
docker run --env-file .deployment/.env.local --name cron-scheduler-gvm -p 8080:8080 -p 1100:1100 nantaaditya/cron-scheduler:0.0.1-gvm
```

About the native image:
- **Base**: built with GraalVM Community 25, runs on `alpaquita-linux-base:glibc` as the same non-root user, with the same ports and no `HEALTHCHECK`.
- **Heap**: `NATIVE_OPTS` (default `-XX:MaximumHeapSizePercent=90 -XX:+ExitOnOutOfMemoryError`). A native image has its own option names: `-XX:MaxRAMPercentage` is rejected and the process exits before it starts.
- **Reflection hints**: a native image only contains what it can see at build time. `configuration/NativeHints` registers the resources and the classes that are created by name (the Quartz classes named in `QUARTZ_THREAD_POOL_CLASS` and `QUARTZ_JOB_STORE_CLASS`, and the validators). It covers the **default** values only, so a different Quartz class needs its own hint. The Quartz job is taken from the Spring context (`QuartzConfiguration`) instead of being created and autowired by reflection, which does not work natively.
- **Native profile** (`-Pnative`): opens JDK packages for the Spring AOT step and enables `-H:+SharedArenaSupport`, which Netty 4.2 needs on JDK 25 to free its buffers.
- **Testing**: nothing in CI builds the native image yet, so run the container once after a dependency upgrade. A broken hint shows up only at runtime.

---

## Database

PostgreSQL, accessed reactively via R2DBC. Schema is defined in `src/main/resources/ddl.sql` (source diagram: `.diagram/cron-erd.puml`) and applied on startup — there is no Flyway migration chain in this service.

![erd](./static/erd.png)

| Table | Purpose |
|---|---|
| `client_request` | Reusable HTTP request template: method, base URL, path, params, headers, payload, timeout |
| `job_executor` | Cron-triggered job bound to a `client_request` (`client_id`), with its trigger cron expression and active flag |
| `job_history` | One row per job execution, tracking `job_executor_id`, execution time, status, and the cron expression used |
| `job_history_detail` | Per-execution detail: the actual `client_request` payload sent and the `result_detail` response captured |

All tables share the same audit columns (`created_by`, `created_date`, `created_time`, `modified_by`, `modified_date`, `modified_time`, `version`) via `BaseEntity`, and use TSID-generated `varchar(64)` primary keys.

Indexes: `client_request.client_name`, `job_executor.job_name`, `job_history_detail.job_history_id`.
