# ADR 0007: Access and operations pipeline

Status: accepted (u4-access-operations)

## Context

u4 adds the API key exemptions, request IDs, one error renderer, a public health answer and the API description with Swagger UI. The service runs on one laptop, its health endpoint is public, and nothing may leave the allow-listed LM Studio hosts.

## Decision

1. **Pipeline order.** Three servlet filters: `RequestIdFilter` (`HIGHEST_PRECEDENCE + 5`), `ApiKeyFilter` (`+ 10`), `QuestionBodyLimitFilter` (`+ 20`). A `401` is answered before the body-size limit, and already carries a request ID. The key filter, the body-size filter and the controller advice render errors through one `ProblemRenderer`.
2. **No Spring Boot Actuator.** One `HealthController` maps only `/actuator/health`. Actuator also serves `/actuator/health/{component}` and group paths whenever health is exposed, and no setting removes them. With no management library, `/actuator`, `/actuator/env`, `/actuator/info` and the health sub-paths have no mapping: `401` without a key, `NOT_FOUND` with one.
3. **Dedicated health pool.** `DbProbe` owns a plain one-connection Hikari pool built from `DataSourceProperties`. It is not a `DataSource` bean, because Spring Boot's own data source backs off when the application declares one, which would move JDBC and Flyway onto it. Health stays truthful when the main pool is exhausted.
4. **Single-flight probes.** One probe in flight per kind; later callers join it. The in-flight marker is cleared only when the probe thread ends, with a backstop that clears a dead marker after twice the probe time. At most two threads per kind and no queue; a refused attempt answers `DOWN`. The LM Studio result is cached for `health.cache-ttl` on a monotonic clock.
5. **springdoc.** `springdoc-openapi-starter-webmvc-ui` 3.2.1, the newest 3.x release; it resolves against Spring Boot 4.1.2. Swagger UI's files come from the packaged WebJar, `persistAuthorization` is false, and the description declares one `X-API-Key` scheme with a relative `servers` entry.
6. **Contract C3 addition.** `ModelGateway.isReachable(Duration)`: one request to the validated chat base URL plus `/models` through the no-redirect transport, with the timeout on that request, no chat permit and no retry. The parameterless `isReachable()` stays for startup.
7. **Catch-all mapping.** A Spring MVC request error with a 4xx status that has no catalogue code (for example an unsupported content type) answers `MALFORMED_REQUEST`; any other unmapped exception answers `INTERNAL_ERROR`, logged by class and top five frames only.

## Consequences

- Health is cheap and cannot overload the database or LM Studio, at the cost of one extra database connection and four small threads.
- Management endpoints cannot appear by accident; adding Actuator later needs a new decision.
- Error bodies are uniform and never carry input.

## Alternatives rejected

- **Actuator with only `health` exposed:** cannot remove the sub-paths (decision 2).
- **A second `DataSource` bean for health:** would replace Boot's main data source (decision 3).
- **Health through the main pool:** an exhausted pool would make health lie and a flood of health calls could starve data requests.
- **SpringDoc replaced by a hand-written description or another library:** more code to maintain, and the plan allows no substitute.
- **Killing a stuck probe thread:** impossible safely; bounded timeouts, a backstop and a thread cap are used instead.
