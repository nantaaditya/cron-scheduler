# Actuator — `/actuator`

> Actuator is served on `ACTUATOR_PORT`, not on the API port, so it is not part of the generated
> [API reference](api-reference.md). The ports and the variables that control it are in
> [ENVIRONMENT_VARIABLES.md](ENVIRONMENT_VARIABLES.md).

Served on its own port, `ACTUATOR_PORT` (default `1100`), never on the API port. These endpoints are not wrapped in `Response<T>`; they use Spring Boot's actuator JSON (`Content-Type: application/vnd.spring-boot.actuator.v3+json`). Which ones exist depends on `ACTUATOR_EXPOSURE_INCLUDE`. The responses below were captured from the running JVM image with the default `*`.

| HTTP Method | GET |
|-------------|-------|
| Endpoint Path | `/actuator/**` on `ACTUATOR_PORT` |

## `GET /actuator/health/liveness` and `GET /actuator/health/readiness`

The probes for the infrastructure (Kubernetes `livenessProbe` and `readinessProbe`, or a load balancer).

**Response `200`**
```json
{ "status": "UP" }
```

Both probes only report the application state, not the database. With Postgres stopped, both stayed `200` (checked), so a database outage does not restart or unready the pod. That matches the listener, which keeps working through a database outage.

## `GET /actuator/health`

Overall health, including the database.

**Response `200`**
```json
{ "groups": ["liveness", "readiness"], "status": "UP" }
```

**Response `503`** — the database is unreachable
```json
{ "groups": ["liveness", "readiness"], "status": "DOWN" }
```

Do not use this endpoint as a probe if a database outage must not restart the pod; use the two probes above.

## `GET /actuator/prometheus`

Metrics in the Prometheus text format (`Content-Type: text/plain;version=0.0.4`), for the scraper.

```text
# HELP application_ready_time_seconds Time taken for the application to be ready to service requests
# TYPE application_ready_time_seconds gauge
application_ready_time_seconds{main_application_class="com.nantaaditya.cronscheduler.CronSchedulerApplication"} 3.475
```

## `GET /actuator/quartz` and `GET /actuator/quartz/jobs`

Scheduler inventory: the Quartz groups, and the job keys in each group (one per job executor).

**Response `200`** — `/actuator/quartz/jobs`
```json
{ "groups": { "WebClientJobGroup": { "jobs": ["0sgnj1z3354jq"] } } }
```

## `GET /actuator/metrics` and `GET /actuator/metrics/{name}`

The first lists the metric names (53 on a fresh start); the second returns one metric.

**Response `200`** — `/actuator/metrics/jvm.memory.used`
```json
{
  "name": "jvm.memory.used",
  "description": "The amount of used memory",
  "baseUnit": "bytes",
  "measurements": [{ "statistic": "VALUE", "value": 172220256 }],
  "availableTags": [{ "tag": "area", "values": ["heap", "nonheap"] }]
}
```

## `GET /actuator/info`

Build and git info. Returns `{}` here, because no `info.*` property is configured.

## Endpoints to restrict in production

With `ACTUATOR_EXPOSURE_INCLUDE=*` these are also served, and the first two are not safe to reach from outside:

| Endpoint | Why it needs restricting |
|---|---|
| `GET /actuator/logfile` | Returns the application log. A client request is logged with its headers, so a created template's `Authorization` header appeared in the log (checked with a fake token: 4 lines, also in the container's stdout) |
| `POST /actuator/loggers/{name}` | Changes a log level at runtime (`204`, no authentication) |
| `GET /actuator/env`, `configprops`, `beans`, `mappings`, `conditions` | Return `200`. `env` masks values (`******`), but they still reveal the configuration and the classpath |

Set `ACTUATOR_EXPOSURE_INCLUDE=health,prometheus,quartz` (or fewer) and keep `ACTUATOR_PORT` reachable only by the probes and the scraper.
