# Code Generation Plan: u4-access-operations

## Summary

- Builds: the access and operations layer of the service.
  - **Access control:** the API key check gains its exemption list (health, the API description and the Swagger UI files, read-only) and answers `401` with the standard error body.
  - **Request IDs:** every request gets an ID that is returned in a header, shown in every log line and echoed in every error body.
  - **Health:** one public `/actuator/health` answer with the database and LM Studio statuses, built so that it cannot overload either.
  - **API docs:** the OpenAPI description and Swagger UI with a key field that is not remembered.
  - **Errors:** one central renderer for every failure, with three new codes and a safe catch-all.
- Touches:
  - `src/main/java/dev/docassistant/{security,operations,gateway}/**` and `pom.xml`
  - `src/main/resources/application.yml`, `.env.example`, `docs/adr/0007-access-and-operations-pipeline.md`
  - tests under `src/test/java/dev/docassistant/**`
- Tests: about 75 new or changed tests. Unit tests per component, plus Testcontainers integration tests for the whole request pipeline, the API description and Swagger UI files, the health pool, and an extended log-safety run with marker strings. No new binary is committed.

Inputs:
- `construction/u4-access-operations/functional-design/`: `functional-spec.md`, `rules.md` (BR16.1 to BR19.4) and `entities.md` (Q1 B, Q2 B, Q3 A, Q4 A).
- `construction/u4-access-operations/nfr-requirements/` and `nfr-design/`: all files.
- `construction/u4-access-operations/infrastructure-design/`: `infrastructure-specification.md`, `monitoring-design.md`, `cicd-pipeline.md`.
- `inception/contract-design/contract-summary.md` (C1, C2, C3), `inception/units-generation/unit-of-work.md` (U4) and `inception/requirements-analysis/requirements.md` (FR5, FR6, FR8, NFR1, NFR2, NFR6 to NFR8, NFR12).
- Stories: US4.1, US4.4, US5.1 and US5.2.

**Testing order (team Testing Contract, custom):** u4 has no citation or page-mapping logic, so every layer is implemented first and then its tests are written and run. The existing tests for the key filter and the error handler keep their intent; only the expected `401` body changes (Step 5).

**Review notes carried into this plan.** All four design reviews ended READY (NFR design after a second round). Their open points are resolved here:

| From | Finding | Resolved in |
|---|---|---|
| Functional design, Major | The 2 s LM Studio probe bound must be enforced, without the chat slot | Step 6: `isReachable(Duration)` with a timeout on its own single request |
| Functional design, Major; NFR design | A public health endpoint must not take pool connections or load LM Studio | Step 7: dedicated one-connection pool, single-flight probes |
| NFR requirements, Major | `/actuator/health/{component}` cannot be removed from Actuator | Step 7: no Actuator; one controller |
| NFR requirements, Major | What "in flight" means for a probe that outlives its timeout | Step 7: the marker stays until the probe thread ends, the thread has hard timeouts, a backstop clears a dead marker, and at most two threads exist per probe |
| NFR design, minor (reviewer, iteration 2) | The probe can run to about 3 s while the caller answers at 2.5 s | Step 7: connection wait is `healthProbeTimeout` minus one second (at least 250 ms, Hikari's minimum) and the query gets the whole seconds that remain, so the probe ends within `healthProbeTimeout`; a later caller joins the probe still running instead of starting a second one |
| Functional design, Minor | AC4.4.1 "lists every endpoint" had no rule | Step 8: a test asserts every `/api/v1` operation is in `/v3/api-docs` |
| Functional design, Minor | The body-size filter must not answer before the key check | Step 4: registration orders +5, +10, +20; Step 10 tests a `413`-sized body without a key gets `401` |
| Functional design, Minor | The log pattern must print the request ID | Step 2: `logging.pattern.level` |
| NFR requirements, Minor | More hostile spellings; `NFR12.18` flaky 12 s | Step 5: extended spelling list; Step 7: a fake clock |
| Infrastructure design, Major | "No HTTP client tool in the image" was wrong | Not a build step: no Compose healthcheck is added, for the reason in `infrastructure-design/memory.md` |
| Infrastructure design, Minor | Swagger UI test mechanism; Compose test details | Steps 8 and 9 |

**Deviations from the design documents, decided here:**
- **Springdoc version.** The design says "the release line that supports the project's Spring Boot version, pinned after checking compatibility". Step 2 resolves the 3.x line against Spring Boot 4.1.2 with `mvnw dependency:resolve` and pins the newest release that resolves. If none resolves, the Unit stops and reports it; no other documentation library is substituted.
- **The `LmStudioProbe` and `ModelGateway`.** `ModelGateway` gains `isReachable(Duration)` (an additive change to contract C3, recorded in the new ADR and in `code-summary.md`; the inception file is not edited). The parameterless `isReachable()` stays for startup use.

## Steps

- [x] **Step 1: Runner readiness.** Run `.\mvnw.cmd -q test "-Dtest=ApiKeyFilterTest,ProblemHandlerTest,StartupChecksTest,ModelGatewayTest" "-Dsurefire.failIfNoSpecifiedTests=false"` on the current code. It must pass, and its result goes in the summary.

- [x] **Step 2: Dependency and configuration** (BR16.6, BR17.2, BR18.3; NFR1.14, NFR7.13, NFR8.17; infrastructure-specification §3)
  - `pom.xml`: add `org.springdoc:springdoc-openapi-starter-webmvc-ui` after resolving the version as in the deviation above. Add no Actuator dependency.
  - `application.yml`: `logging.pattern.level: "%5p [%X{requestId:--}]"`; `springdoc.api-docs.path: /v3/api-docs`; `springdoc.swagger-ui.path: /swagger-ui.html`; `springdoc.swagger-ui.persist-authorization: false`; `springdoc.show-actuator: false`; `health.cache-ttl: ${HEALTH_CACHE_TTL:10s}`; `health.probe-timeout: ${HEALTH_PROBE_TIMEOUT:2s}`.
  - `.env.example`: two commented lines, `# HEALTH_CACHE_TTL=10s` and `# HEALTH_PROBE_TIMEOUT=2s`, each with a one-line explanation.
  - `HealthProperties` (package `operations`, a typed `@ConfigurationProperties` record) with startup validation: cache window at least 1 s, probe timeout at least 100 ms, otherwise startup fails with an error naming the setting. Test: `HealthPropertiesTest` (defaults, both lower bounds, a non-duration value).

- [x] **Step 3: Error catalogue and the shared renderer** (BR19.1 to BR19.4, BR16.4; NFR7.17, NFR12.17)
  - `ErrorCode`: add `UNAUTHORIZED` (401), `NOT_FOUND` (404) and `METHOD_NOT_ALLOWED` (405) with fixed titles and details. Existing codes unchanged.
  - New `ProblemRenderer` (package `operations`): `ResponseEntity<ProblemDetail> render(code, detail, properties)` for the advice, and a string-built `json(code, requestId, instance)` and `write(response, code)` for filters. Every body carries `type`, `title`, `status`, `detail`, `code`, `requestId` and `instance` (the path only). The existing `ProblemHandler.problemJson(ErrorCode)` stays and delegates, so the question body-size filter keeps working.
  - `ProblemHandler`: use the renderer; add `NoResourceFoundException` to `NOT_FOUND`, `HttpRequestMethodNotSupportedException` to `METHOD_NOT_ALLOWED` with an `Allow` header, and a catch-all for `Exception` that logs `request.error` with the class and the top five frames only (BR17.4) and answers `INTERNAL_ERROR`. If rendering fails, a constant `INTERNAL_ERROR` body is written.
  - Tests: `ProblemRendererTest` (field set, `requestId` equals the header value, escaping, fallback), `ProblemHandlerTest` extended (the three new mappings; a catch-all test whose exception message holds a marker string and asserts the log line and the body contain no marker; a rendering failure). Existing `ProblemHandlerTest` expectations keep their intent.

- [x] **Step 4: Request ID filter** (BR17.1, BR17.2; NFR7.15, NFR8.16, NFR12.16)
  - `RequestIdFilter` (package `operations`) registered at `HIGHEST_PRECEDENCE + 5` through an `OperationsConfiguration`: take the `X-Request-Id` header only when it appears once and matches `[A-Za-z0-9._-]{1,64}`, otherwise generate a random ID; set the response header first; put the ID in the request attribute `requestId` and the logging context; remove it in `finally`.
  - Tests: `RequestIdFilterTest` (a good ID is kept; a line break, quote, space, 65 characters and a repeated header are replaced and never logged; the header is set on the response; the context is cleared after a thrown exception, with two requests run in a row on one thread).

- [x] **Step 5: Access control** (BR16.1 to BR16.4; NFR7.10 to NFR7.12, NFR8.21)
  - `ExemptionPolicy` (package `security`) with the five entries of `entities.md`: `GET` and `HEAD` only; the existing plain-address rule; exact match on four paths and a prefix on `/swagger-ui/`. Move the plain-address code out of `ApiKeyFilter` into it, unchanged in behaviour.
  - `ApiKeyFilter` uses the policy and answers `401` through the renderer (Problem Details, code `UNAUTHORIZED`, `X-Request-Id` already set, no `WWW-Authenticate`). The log line becomes `request.unauthorized method=<m> keyPresent=<bool>`, with no path and no query string.
  - `SecurityConfiguration` builds the policy instead of the empty `EXEMPT_PATHS` set.
  - Tests: `ExemptionPolicyTest` (the list asserted exactly; every spelling in security-design section 2, including a trailing slash, a leading `//`, a backslash, `%2e`, upper case, `;`, `OPTIONS`, `POST`, `PUT`, `DELETE`, and a method-override header), `ApiKeyFilterTest` updated (the `401` is the same bytes for a missing, empty, short, long and wrong key and for an unknown path; no `WWW-Authenticate`; constant-time comparison still used; the key never in a log line).

- [x] **Step 6: Gateway reachability with a time limit** (BR18.3; NFR12.14, NFR2.6)
  - `ModelGateway`: add `boolean isReachable(Duration timeout)`; keep `isReachable()`.
  - `LmStudioModelGateway`: implement it with one request to the validated chat base URL plus `/models`, sent through the existing no-redirect transport with the timeout on that request; no chat slot, no retry. Any exception or non-2xx status is `false`.
  - Tests in `ModelGatewayTest` (a stub server): answers in time gives `true`; answers after the timeout gives `false` within the limit; a `3xx` redirect is not followed; a connection refused gives `false`; a running chat call does not delay the probe.

- [x] **Step 7: Health** (BR18.1 to BR18.5; NFR1.12, NFR1.13, NFR6.12, NFR6.13, NFR7.14, NFR8.20, NFR12.14, NFR12.15, NFR12.18)
  - `SingleFlightProbe` (one probe in flight; later callers join it; the marker is cleared only when the probe thread ends, with a backstop that clears a dead marker after twice the probe time; at most two threads per probe kind, no queue, a refused attempt answers `DOWN`); `HealthStatusAggregator`; `DbProbe` (owns a plain Hikari pool built from `DataSourceProperties`, not a `DataSource` bean, size 1, `initializationFailTimeout` -1, connection wait `healthProbeTimeout` minus one second and at least 250 ms, query timeout the whole seconds that remain and at least one, closed on shutdown); `LmStudioProbe` (cached result with an injected monotonic clock, calls the gateway's time-limited method); `HealthTransitionLogger` (one `health.changed` line per change); `HealthController` mapping only `/actuator/health`, catching `Throwable`, with the response body of contract C1 and HTTP 200 for `UP`, 503 otherwise.
  - Tests: `HealthStatusAggregatorTest` (the four-row table), `SingleFlightProbeTest` (100 callers share one probe; a hung probe is not joined forever; a third attempt with two stuck threads answers `DOWN`; the marker clears when the thread ends), `DbProbeTest` (a healthy database; an unreachable address gives `DOWN` within the limit; the pool has size 1), `LmStudioProbeTest` (a fake clock: fresh, stale and recovery after the window; a probe that throws), `HealthTransitionLoggerTest` (steady status logs nothing), `HealthControllerTest` (200 and 503 bodies; statuses only; a thrown probe still gives a full body, never `500`).

- [x] **Step 8: API description and Swagger UI** (BR16.5, BR16.6; NFR1.14, NFR2.6, NFR7.13)
  - `ApiDocsConfiguration` (package `operations`): an `OpenApiCustomizer` that declares the `X-API-Key` header scheme, applies it to every `/api/v1` operation and marks health as needing none; a relative `servers` entry.
  - Tests (`ApiDocsIT`): `/v3/api-docs` and `/swagger-ui.html` load without a key; every `/api/v1` operation is in the description; `/v3/api-docs/swagger-config` has `persistAuthorization` false; the Swagger UI page and every file it links to contain no host other than the service's own; the description holds no marker text.

- [x] **Step 9: Compose and settings checks** (BR16.7; NFR7.16)
  - `ComposeFileTest`: parse `docker-compose.yml` (short and long `ports` syntax); assert `app` publishes exactly `127.0.0.1:8080:8080`, and fails for `0.0.0.0`, an unprefixed `8080:8080` and any extra entry; assert `db` has no `ports`.
  - No change to `docker-compose.yml` itself: the mapping is already correct.

- [x] **Step 10: Pipeline integration tests and log safety** (BR16.1, BR17.3, BR17.6, BR19.1; NFR1.11, NFR6.13, NFR7.14, NFR8.16 to NFR8.19)
  - `AccessOperationsIT` (Testcontainers): the full order (a body larger than the question limit without a key gets `401`, not `413`); `X-Request-Id` header equals the body `requestId` for `200`, `401`, `400`, `404` and `500`; the five `/actuator` paths of NFR7.14 get `401` without a key and `404` with one; health `UP`; health `DEGRADED` with a stopped LM Studio stub; the main pool keeps its normal size, Flyway and the repositories use it, and the health pool has one connection; a `401` makes no database call.
  - `LogSafetyIT` extended: marker strings for the question, document text, file name and key; flows for a question, an ingestion, a `401`, a malformed body, a wrong method, an unknown path and a forced unexpected exception; every captured line at INFO and DEBUG has no marker and each request's lines carry its ID.
  - Update existing tests that assumed the old empty `401` body (`ApiKeyContainerIT` and any other) to expect the Problem Details body.

- [x] **Step 11: Architecture rules** (NFR2.6, NFR8.17)
  - `ArchitectureTest`: keep the existing rule that only `gateway` uses model clients; add a rule that no class uses `@Async`, `AsyncContext` or `DeferredResult` for request handling (so the request ID stays on its thread); add a rule that `security` and `operations` reach `gateway` only through `ModelGateway`. Add the rogue-fixture style tests the file already uses.

- [x] **Step 12: Documentation** (contract C3 addition; deviations above)
  - `docs/adr/0007-access-and-operations-pipeline.md`: the pipeline order, no Actuator, the dedicated health pool, single-flight probes, the springdoc choice and the C3 addition (`isReachable(Duration)`), with alternatives rejected.

- [x] **Step 13: Full build and unit verification.** Run `.\mvnw.cmd verify` (formatting, all tests, the 80% coverage floor) and then the recorded verification command `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-unit.ps1` (Docker Desktop must be running; LM Studio must be running with the chat and embedding models loaded). Write `code-summary.md`, `source-manifest.json` and `traceability.json`.

## Testing Contract

```json
{
  "version": 1,
  "methodology": "custom",
  "source": "team",
  "ordering": "Tests are written before implementation for the citation and page-mapping logic; for every other layer, implement the layer, then write and run its tests.",
  "scope": "mvp",
  "test_strategy": "standard",
  "project_type": "greenfield",
  "applicable_notes": [
    {
      "layer": "org",
      "text": "We treat tests as a first-class deliverable in every Bolt. The specific\nmethodology (TDD, BDD, ATDD, or classic test-after) is affirmed at\npractices-discovery and recorded in `team.md` under this heading with explicit\n`Methodology` and `Ordering` fields; Code Generation resolves those fields\nindependently from coverage, tooling, and scope notes.\n\nWhen no posture has been affirmed, our default per scope is:\n- **Methodology**: test-after\n- **Ordering**: implement each applicable testable layer, then write and run\n  that layer's tests.\n- `mvp`, `enterprise`, `feature`, `infra` add an 80% line-coverage\n  floor and CI execution before merge.\n- `bugfix`, `security-patch` add a targeted regression for the specific\n  bug/vulnerability and require the existing suite to remain green.\n- `express` uses the Minimal strategy: requirement-driven unit tests (one per\n  requirement, with a happy-path floor per component); existing tests remain\n  green.\n- `poc`, `refactor`, `workshop`, `classic` add no extra new-test floor and require the\n  existing suite to remain green.\n\nThe active `Test Strategy` still applies in every scope and determines test\nvolume/types. Scope floors are additive; they never reduce or replace the\nselected strategy.\n\nBuild and Test verifies defined coverage floors and affirmed quality targets;\nthey may not be weakened to make a step pass.\n\nAffirm a stricter posture in `team.md` if the team commits to one."
    },
    {
      "layer": "team",
      "text": "Tests are part of every Bolt, not a separate step at the end.\n\n- **Methodology**: custom\n- **Ordering**: Tests are written before implementation for the citation and page-mapping logic; for every other layer, implement the layer, then write and run its tests.\n- **Methodology evidence**: the owner chose test-first for citation and page mapping because tests written straight after the agent's own code tend to approve whatever the code does, bugs included. Citation correctness is the product's core promise, so its expected behaviour is pinned down before the code exists. Elsewhere, test-after keeps the pace up.\n- **Build tool**: Maven with the Maven Wrapper committed (`mvnw` / `mvnw.cmd`), so the build runs without a separate Maven install.\n- **Unit tests**: JUnit 5, Mockito and AssertJ. LM Studio is replaced by fakes in unit tests (test doubles of the chat and embedding models, or a stubbed HTTP server), so unit tests never need LM Studio running.\n- **Integration tests**: Testcontainers with the `pgvector/pgvector` PostgreSQL image for the repository and vector-search layer. They need Docker Desktop running and nothing else.\n- **Coverage floor**: JaCoCo enforces an 80% line-coverage floor in the build, so falling below it fails `mvnw verify`. Any exclusion (for example the Spring Boot main class) is listed in the POM.\n- **Verify command**: `mvnw.cmd verify` on Windows (`./mvnw verify` elsewhere) runs the formatting check, compile, unit tests, integration tests and the coverage check. With no CI server, this local build stands in for \"CI execution before merge\".\n- **Evaluation set** (backlog IB-07): the roughly 20 answerable and 5 unanswerable questions run against the live stack and live LM Studio. It is a separate command, not part of the verify command and not a coverage gate, because its result depends on the loaded model. We run it before tagging a release and after any model or prompt change.\n- **Test data**: only public sample PDFs are committed. Confidential documents never enter the repository or the test suite.\n- Every test covers the happy path and at least two error or edge cases. Tests that pass regardless of the implementation are not accepted."
    }
  ],
  "obligations": {
    "strategy": "standard",
    "strategy_volume": [
      "Five to eight tests per component.",
      "Unit tests plus integration tests for key boundaries.",
      "Add E2E, performance, or security tests when requirements demand them."
    ],
    "scope_floor": [
      "Meet an 80% line-coverage floor.",
      "Run the selected tests in CI before merge."
    ],
    "combination_rule": "Apply every selected-strategy obligation and every scope-floor obligation; neither replaces the other, and a targeted scope regression may add the narrowest necessary test type beyond the strategy default."
  },
  "plan_profile": {
    "methodology": "custom",
    "runner_step": "Bootstrap the minimal test runner/configuration and record the exact unit-scoped command.",
    "runner_ready_before_first_test": true,
    "testable_layers": [
      "Data model / database behavior",
      "Repository / data access",
      "Business logic",
      "API / endpoint",
      "Frontend behavior"
    ],
    "steps": [
      "Project structure and production configuration skeleton.",
      "Bootstrap the minimal test runner/configuration and record the exact unit-scoped command.",
      "Custom ordering - Tests are written before implementation for the citation and page-mapping logic; for every other layer, implement the layer, then write and run its tests.",
      "Implementation and tests - preserve that exact ordering; do not convert it to layer-local TDD.",
      "Environment/build configuration.",
      "Documentation and traceability."
    ]
  },
  "input_sha256": "sha256:3e7206aea59768ea9f64ff1fe67a339e81f4ba696c601a4a0816ea80b90d1c22",
  "contract_sha256": "sha256:101ce2fce3dca8f9e0ff968aaf00457a8024706f7913bba996c8296ac14eaf01"
}
```
