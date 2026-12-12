# syntax=docker/dockerfile:1
# Expects the jar to be built first: ./mvnw package -DskipTests
ARG BASE_IMAGE=bellsoft/liberica-runtime-container:jre-25-slim-musl

# Runs on the machine that does the build, not on the target platform: the release builds arm64
# under QEMU, and a JVM under emulation is slow and unreliable. Nothing here depends on the CPU.
FROM --platform=$BUILDPLATFORM ${BASE_IMAGE} AS extract

# CVE-2026-114938 (Java4Shell): the JDK Base64 decoder corrupts memory on x86-64 CPUs with
# AVX-512 VBMI. Fixed in JDK 25.0.5.1. Fail the build instead of shipping an older JDK. The release
# builds on x86-64, so this checks the same base image the amd64 image is made from.
ARG MIN_JAVA_VERSION=25.0.5.1
RUN version="$(java -XshowSettings:properties -version 2>&1 | sed -n 's/^ *java.version = //p')" \
  && [ "$(printf '%s\n%s\n' "${MIN_JAVA_VERSION}" "${version}" | sort -V | head -n1)" = "${MIN_JAVA_VERSION}" ] \
  || { echo "JDK '${version}' is older than ${MIN_JAVA_VERSION} (CVE-2026-114938)"; exit 1; }

# Split the Spring Boot jar into layers so a release that only changes the application code
# re-uploads a few hundred KB instead of the whole dependency set.
WORKDIR /extract
COPY target/*.jar app.jar
RUN java -Djarmode=tools -jar app.jar extract --layers --destination layers

FROM ${BASE_IMAGE}

LABEL org.opencontainers.image.authors=nantaaditya
LABEL org.opencontainers.image.url=https://hub.docker.com/repository/docker/nantaaditya/cron-scheduler/
LABEL org.opencontainers.image.source=https://github.com/nantaaditya/cron-scheduler
LABEL org.opencontainers.image.title=cron-scheduler
LABEL JDK_VERSION=25
LABEL JDK_DISTRIBUTION=liberica
LABEL JDK_BUILD_VERSION=jre-25-slim-musl

ENV TZ=Asia/Jakarta

# The slim base image has no package manager (no apk), so OS patches arrive with a rebuilt base
# image. The release workflow builds with pull: true to always get the latest one.

# Run as a non-root user. The code is owned by root and read-only to it; only /app/logs is writable.
RUN addgroup -S -g 10001 app \
  && adduser -S -H -u 10001 -G app -s /sbin/nologin app

WORKDIR /app
RUN mkdir logs && chown app:app logs
COPY --from=extract /extract/layers/dependencies/ ./
COPY --from=extract /extract/layers/spring-boot-loader/ ./
COPY --from=extract /extract/layers/snapshot-dependencies/ ./
COPY --from=extract /extract/layers/application/ ./

USER app

# Heap is a share of the container limit rather than a fixed size. Replace JAVA_OPTS to change the
# defaults, or set JAVA_OPTS_EXTRA to add flags on top of them.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=90 -XX:+ExitOnOutOfMemoryError -XX:-UsePerfData --enable-native-access=ALL-UNNAMED"
ENV JAVA_OPTS_EXTRA=""

# Traffic is served on SERVER_PORT (default 8080) and actuator on its own ACTUATOR_PORT (default
# 1100). Both stay above 1023 so a non-root user can bind them, also on Kubernetes. EXPOSE only
# documents the defaults. Health probing is left to the infrastructure, not baked into the image.
EXPOSE 8080 1100

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS $JAVA_OPTS_EXTRA -jar /app/app.jar"]
