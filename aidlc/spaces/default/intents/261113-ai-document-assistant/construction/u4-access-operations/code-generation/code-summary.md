# Code Summary: u4-access-operations

Plan: `code-generation-plan.md` (Steps 1 to 13). Testing Contract: custom (no citation or page-mapping logic in this Unit, so each layer was implemented first and then tested).

## What was built

| Area | Result |
|---|---|
| Access control | `ExemptionPolicy` holds the five-entry list (`GET` and `HEAD` only; plain-address rule; four exact paths and the `/swagger-ui/` prefix). `ApiKeyFilter` uses it and answers `401` through `ProblemRenderer` with the same body for every kind of failure |
| Request IDs | `RequestIdFilter` at order +5: accepts `[A-Za-z0-9._-]{1,64}` once, otherwise generates an ID; header, request attribute and logging context; cleared in `finally`. The log pattern prints it |
| Errors | `ErrorCode` gains `UNAUTHORIZED`, `NOT_FOUND`, `METHOD_NOT_ALLOWED`. `ProblemRenderer` is the one renderer (also used by the key filter and the question body-size filter). `ProblemHandler` gains the new mappings and a catch-all that logs the class and the top five frames only |
| Health | `HealthController` serves only `/actuator/health`. `DbProbe` owns a one-connection Hikari pool (not a `DataSource` bean). `LmStudioProbe` caches the result with a monotonic clock. `SingleFlightProbe` shares one probe among callers. `HealthStatusAggregator`, `HealthTransitionLogger`, `HealthReport`, `HealthProperties` complete it. No Actuator dependency |
| API docs | springdoc `3.2.1` (`springdoc.version` property in `pom.xml`). `ApiDocsConfiguration` declares the `X-API-Key` scheme on every `/api/v1` operation. Swagger UI does not persist the key |
| Gateway | `ModelGateway.isReachable(Duration)`: one request to the chat base URL plus `/models` over the no-redirect transport, with its own timeout, no chat slot, no retry. **This is an additive change to contract C3.** The inception contract file is not edited; the change is recorded in `docs/adr/0007-access-and-operations-pipeline.md` |
| Settings | `HEALTH_CACHE_TTL` (default 10s) and `HEALTH_PROBE_TIMEOUT` (default 2s), validated at startup, documented in `.env.example` |

## Files

Source, 14 created and 6 modified under `src/main/java/dev/docassistant/{operations,security,gateway,answering}`; `pom.xml`, `application.yml`, `.env.example` modified; `docs/adr/0007-access-and-operations-pipeline.md` created. The full list is in `source-manifest.json`.

## Key implementation decisions

- **No Actuator.** One controller maps the single path, so no `/actuator/health/{component}` or other management path exists.
- **Health pool is a plain object** owned by `DbProbe`, so Spring Boot's main data source (JDBC and Flyway) is unchanged. `AccessOperationsIT` proves the main pool keeps its size, the health pool has one connection, and a `401` makes no `getConnection()` call.
- **Probe bounds.** The in-flight marker clears when the probe thread ends. The connection wait is the probe timeout minus one second (at least 250 ms) and the query gets the remaining whole seconds, so one probe ends within `healthProbeTimeout`.
- **Swagger UI default URL.** The packaged initializer pointed at a public demo address, which would have been an outbound call from the browser. `springdoc.swagger-ui.disable-swagger-default-url: true` removes it; `ApiDocsIT` scans the page, styles and initializer for foreign hosts.

## Test coverage summary

505 tests ran in `.\mvnw.cmd verify` with 0 failures and 0 errors (82 integration tests). Line coverage 94.1% (2011 of 2136 lines), above the 80% floor. Spotless passed.

| Class | Tests |
|---|---|
| `ExemptionPolicyTest` | 49 |
| `ModelGatewayTest` (5 new) | 33 |
| `ApiKeyFilterTest` (rewritten for the Problem Details `401`) | 27 |
| `ProblemHandlerTest` (extended) | 24 |
| `RequestIdFilterTest` | 18 |
| `ProblemRendererTest` | 8 |
| `ComposeFileTest` | 7 |
| `AccessOperationsIT` | 7 |
| `HealthPropertiesTest`, `HealthStatusAggregatorTest`, `SingleFlightProbeTest`, `LmStudioProbeTest`, `HealthControllerTest`, `ApiDocsIT` | 6 each |
| `DbProbeTest` | 5 |
| `ApiKeyContainerIT` (2 new), `LogSafetyIT` (1 new, all u4 flows with marker strings) | 5, 4 |
| `HealthTransitionLoggerTest` | 3 |
| `ArchitectureTest` (3 new: no async request handling, gateway access only through `ModelGateway`) | 10 |

## Tests written but not executed in this stage

None. The recorded Construction Verification Command, `scripts/verify-unit.ps1`, needs LM Studio and runs at the Unit's checkpoint, not here.

## Deviations from the plan

1. **Catch-all mapping.** A Spring MVC 4xx error with no catalogue code (for example a wrong `Content-Type`) answers `MALFORMED_REQUEST` (400) in the standard body. Without it, the catch-all would have turned it into a `500`, and Spring's own default body is forbidden by BR19.4. Recorded in the ADR.
2. **`QuestionBodyLimitFilter`** answers through `ProblemRenderer.write`, so its body carries `requestId` and `instance`. `ProblemHandler.problemJson(ErrorCode)` is kept and returns the placeholder request ID `-`.
3. **`instance` in the `401` body** is the caller's own request path, URI-quoted. A missing key on a known and on an unknown path differ only in `instance` and `requestId`; the test asserts exactly that. (Plan: same answer for an unknown path. The path is the caller's own text, so this does not reveal which paths exist.)
4. **Swagger UI default URL** disabled (above), a setting the plan did not list.
5. **Test-support additions:** `DbProbe.poolConnections()` (package-private) for the one-connection assertion, and a spy `DataSource` in `AccessOperationsIT`.
6. **Process note:** the developer ran two `sed -i` edits (on `QuestionBodyLimitFilter.java` and `ArchitectureTest.java`) instead of the edit tool. The files compile and are covered by the passing build.
