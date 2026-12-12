# Environment Variables Reference

> Auto-generated from `src/main/resources/application.yml`.
> Last updated: 2026-12-12

## Legend

| Symbol | Meaning                                           |
|--------|---------------------------------------------------|
| 🔒     | Secret — never commit; rotate if exposed          |
| 🔑     | PCI-DSS relevant — restrict access                |
| ✅      | Required — no default; app won't start without it |

---

## Go-Live Checklist

Before deploying to production, verify:

- [ ] `DB_URL`, `DB_USER`, `DB_PASS` point to the production R2DBC database
- [ ] `DB_PASS` is rotated from the default placeholder value
- [ ] `DB_POOL_SIZE` / `DB_MAX_POOL_SIZE` are sized for expected production load
- [ ] `APP_LOG_LEVEL` is not left at `DEBUG`/`TRACE` in production
- [ ] `QUARTZ_JOB_STORE_CLASS` is left at `RAMJobStore`. Nothing is lost on a restart: every job is scheduled again from the `job_executor` table at startup. A JDBC job store is not supported (no Quartz tables, no datasource)
- [ ] `QUARTZ_THREAD_COUNT` matches the concurrency the scheduler is expected to handle
- [ ] `CONNECT_TIME_OUT`, `RESPONSE_TIME_OUT`, `READ_TIME_OUT`, `WRITE_TIME_OUT` are tuned for production network conditions
- [ ] `ACTUATOR_EXPOSURE_INCLUDE` is restricted for production (the default `*` exposes all Actuator endpoints, including `env` and `configprops`)
- [ ] `ACTUATOR_PORT` is reachable by the probes and the metrics scraper only, not by API clients
- [ ] `logfile` and `loggers` are not exposed: `/actuator/logfile` returns the application log, which contains the request headers of every client request (including `Authorization`), and `POST /actuator/loggers/{name}` changes log levels without authentication (see [actuator.md](actuator.md))
- [ ] Liveness and readiness probes point at `/actuator/health/liveness` and `/actuator/health/readiness` on `ACTUATOR_PORT` (the image has no `HEALTHCHECK`)
- [ ] The container has a memory limit: the heap is a percentage of it (`JAVA_OPTS` / `NATIVE_OPTS`)

---

## 1. Server

| Variable    | Description                          | Type    | Default | Required | Sensitivity | Nonprod Value | Prod Value | Notes |
|-------------|--------------------------------------|---------|---------|----------|-------------|---------------|------------|-------|
| SERVER_PORT               | HTTP port of the REST API and Swagger UI                                      | Integer | `8080`  | No       |             |               |                       | Above 1023, so a non-root container can bind it on Kubernetes                    |
| ACTUATOR_PORT             | Separate port for Actuator (`/actuator/**`: health, Prometheus, Quartz, ...)  | Integer | `1100`  | No       |             |               |                       | Not served on `SERVER_PORT`. Do not publish it to API clients, use it for probes and scraping |
| ACTUATOR_EXPOSURE_INCLUDE | Actuator endpoints to expose                                                  | String  | `*`     | No       |             |               | `health,prometheus`   | `*` also exposes `env`, `configprops` and `loggers`. Restrict in production      |
| ACTUATOR_SAMPLING         | Share of requests that are traced (`1.0` = all)                               | Double  | `1.0`   | No       |             |               |                       | Lower it under high traffic to reduce tracing overhead                           |

---

## 2. Database (R2DBC)

| Variable         | Description                                      | Type              | Default                                     | Required | Sensitivity | Nonprod Value | Prod Value | Notes                                                 |
|------------------|--------------------------------------------------|-------------------|---------------------------------------------|----------|-------------|---------------|------------|-------------------------------------------------------|
| DB_URL           | R2DBC connection URL for the PostgreSQL database | URL               | `r2dbc:postgresql://localhost:5432/cron_db` | No       |             |               |            |                                                       |
| DB_USER          | Database username                                | String            | `user`                                      | No       | 🔒 Secret   |               |            |                                                       |
| DB_PASS          | Database password                                | String            | `password`                                  | No       | 🔒 Secret   |               |            | ⚠️ Rotate before prod — default is a weak placeholder |
| DB_POOL_SIZE     | Initial R2DBC connection pool size               | Integer           | `5`                                         | No       |             |               |            |                                                       |
| DB_MAX_POOL_SIZE | Maximum R2DBC connection pool size               | Integer           | `10`                                        | No       |             |               |            |                                                       |
| DB_IDLE_TIME     | Maximum time a pooled connection may sit idle    | String (duration) | `30s`                                       | No       |             |               |            | Duration string, e.g. `30s`                           |
| DB_LIFE_TIME     | Maximum lifetime of a pooled connection          | String (duration) | `60S`                                       | No       |             |               |            | Duration string, e.g. `60S`                           |

---

## 3. Logging

| Variable                 | Description                                                            | Type    | Default              | Required | Sensitivity | Nonprod Value | Prod Value | Notes                                              |
|--------------------------|------------------------------------------------------------------------|---------|----------------------|----------|-------------|---------------|------------|----------------------------------------------------|
| APP_LOG_LEVEL            | Root logging level                                                     | String  | `INFO`               | No       |             |               |            | Avoid `DEBUG`/`TRACE` in production                |
| WEB_CLIENT_JOB_LOG_LEVEL | Logging level for `reactor.netty.http.client` (WebClient HTTP traffic) | String  | `DEBUG`              | No       |             |               |            | Verbose in nonprod; consider raising in production |
| LOG_NAME                 | Log file name written under `logs/`                                    | String  | `cron-scheduler.log` | No       |             |               |            |                                                    |
| MAX_LOG_HISTORY          | Number of days of rolled log files to retain                           | Integer | `14`                 | No       |             |               |            |                                                    |

---

## 4. Web Client Job Configuration

| Variable          | Description                                                     | Type    | Default | Required | Sensitivity | Nonprod Value | Prod Value | Notes |
|-------------------|-----------------------------------------------------------------|---------|---------|----------|-------------|---------------|------------|-------|
| CONNECT_TIME_OUT  | WebClient connect timeout (seconds) for job HTTP calls          | Integer | `10`    | No       |             |               |            |       |
| RESPONSE_TIME_OUT | Overall response timeout (seconds) for job HTTP calls; a client's own `timeoutInMillis` above 0 replaces it | Integer | `10`    | No       |             |               |            |       |
| READ_TIME_OUT     | Idle time (seconds) before a pooled job connection is closed    | Integer | `10`    | No       |             |               |            |       |
| DB_QUERY_TIME_OUT | Longest wait for one job history write (e.g. `10s`)             | Duration| `10s`   | No       |             |               |            |       |
| WRITE_TIME_OUT    | WebClient write timeout (seconds) for job HTTP calls            | Integer | `10`    | No       |             |               |            |       |
| MAX_CONNECTION_PER_HOST| Most simultaneous connections to one host for job HTTP calls    | Integer | `25`    | No       |             |               |            |       |

---

## 5. Quartz Scheduler Configuration

| Variable                 | Description                                                         | Type         | Default                             | Required | Sensitivity | Nonprod Value | Prod Value | Notes                                                                                                  |
|--------------------------|---------------------------------------------------------------------|--------------|-------------------------------------|----------|-------------|---------------|------------|--------------------------------------------------------------------------------------------------------|
| QUARTZ_INSTANCE_NAME     | Quartz scheduler instance name                                      | String       | `cron-scheduler`                    | No       |             |               |            |                                                                                                        |
| QUARTZ_THREAD_POOL_CLASS | Fully-qualified class name of the Quartz thread pool implementation | String       | `org.quartz.simpl.SimpleThreadPool` | No       |             |               |            |                                                                                                        |
| QUARTZ_THREAD_NAME       | Base name for Quartz worker threads                                 | String       | `cron-scheduler`                    | No       |             |               |            |                                                                                                        |
| QUARTZ_THREAD_COUNT      | Number of worker threads in the Quartz thread pool                  | Integer      | `20`                                | No       |             |               |            |                                                                                                        |
| QUARTZ_THREAD_PRIORITY   | Thread priority for Quartz worker threads                           | Integer      | `5`                                 | No       |             |               |            |                                                                                                        |
| QUARTZ_JOB_STORE_CLASS   | Fully-qualified class name of the Quartz job store implementation   | String       | `org.quartz.simpl.RAMJobStore`      | No       |             |               |            | In-memory store, and the only supported one. Jobs are scheduled again from the `job_executor` table at startup, so nothing is lost on a restart. A JDBC store would need Quartz tables and a datasource, which this app does not have |
| QUARTZ_MISFIRE_THRESHOLD | Quartz misfire threshold                                            | Integer (ms) | `60000`                             | No       |             |               |            | Value is in milliseconds                                                                               |

---

## 6. Container Image

Set on the container, not read from `application.yml`. See the Docker sections of the README.

| Variable        | Description                                                                 | Type   | Default                                                                                                               | Required | Sensitivity | Nonprod Value | Prod Value | Notes |
|-----------------|-----------------------------------------------------------------------------|--------|-----------------------------------------------------------------------------------------------------------------------|----------|-------------|---------------|------------|-------|
| JAVA_OPTS       | JVM flags of the JVM image. Replace it to change the defaults               | String | `-XX:MaxRAMPercentage=90 -XX:+ExitOnOutOfMemoryError -XX:-UsePerfData --enable-native-access=ALL-UNNAMED`            | No       |             |               |            | The heap is 90% of the container memory limit. Run with a limit |
| JAVA_OPTS_EXTRA | Extra JVM flags added after `JAVA_OPTS`                                     | String | empty                                                                                                                 | No       |             |               |            | Use this to add flags without losing the defaults |
| NATIVE_OPTS     | Runtime flags of the GraalVM native image (`Dockerfile-GraalVM`)            | String | `-XX:MaximumHeapSizePercent=90 -XX:+ExitOnOutOfMemoryError`                                                           | No       |             |               |            | Native-image option names: `-XX:MaxRAMPercentage` is rejected and the process exits |
