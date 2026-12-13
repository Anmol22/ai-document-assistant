## Review

**Verdict:** READY
**Reviewer:** aidlc-architecture-reviewer-agent
**Date:** 2026-11-28T09:59:02Z
**Iteration:** 1
**Verdict Dictated:** no

### Findings

| ID | Severity | Location | Finding | Required action | Status |
|---|---|---|---|---|---|
| R-01 | Minor | src/main/java/dev/docassistant/operations/ProblemRenderer.java > write() and instance(), lines 101-109 | The 401 body carries the caller's own request path in `instance`, so a known and an unknown path differ in that field, not only in `requestId`. The design (NFR7.12) asked for identical bytes apart from the request ID. The caller already knows the path it sent, and the path is URI-quoted and JSON-escaped, so this is not an oracle and not an injection. It is still a deviation from the written requirement. | Record deviation (3) in ADR 0007 or the NFR text so the requirement and the code agree. Alternatively omit `instance` on the 401 only. | New |

### Validation Tool Results

| Tool | Result | Interpretation |
|---|---|---|
| `.\mvnw.cmd -q test` with the 15 named test classes (HealthPropertiesTest through ArchitectureTest) | Exit code 0, no failures. The output holds only application log lines from the tests, such as `request.unauthorized method=GET keyPresent=false`. None of them contains a key, path or query. | The unit-level tests for the filters, exemption policy, probes, health controller, compose file and ArchUnit rules pass. I did not re-run the full `verify` (505 tests, 94.1%, reported by the build) or the live smoke script, which needs LM Studio and runs at the Unit checkpoint. |

### Attack walk-through (what I tried and could not break)

- **Exemption spellings** (`ExemptionPolicy.java` lines 61-87): a request is exempt only for GET or HEAD, only with a plain raw URI, and only when the normalized path equals one of the exact entries or starts with `/swagger-ui/`.
  - Rejected raw URIs: `;`, `%`, `\`, a doubled slash, and `.` or `..` segments, so these spellings need a key.
  - Upper-case paths and a trailing slash on the exact entries fail the exact compare, so they need a key.
  - POST and other methods on the exempt paths need a key.
  - Method override is not available, because no hidden-method filter is registered.
  - The list is exactly five entries, with no setting that adds one.
- **Filter order:** the request ID filter is at +5, the key filter at +10 (`SecurityConfiguration.java` line 19), and the question body limit at +20 on `/api/v1/questions` only. A 401 is written before any body read, since `ApiKeyFilter` never touches the input stream.
- **Request ID and MDC:** the ID is accepted only when the header appears once and matches `[A-Za-z0-9._-]{1,64}` (`RequestIdFilter.java` lines 83-92). A rejected value is never logged or echoed. The MDC entry is removed in a `finally`. The log pattern prints `%X{requestId:--}` (`application.yml` line 42).
- **Catch-all** (`ProblemHandler.java` lines 169-195): it logs the class name and the top five frames only, never the exception message or the exception object. If rendering fails it falls back to a constant body. All other handlers log fixed codes, simple class names or field names.
- **Health:** `HealthController` maps only `/actuator/health`, and there is no Actuator dependency. The controller catches Throwable at every step, so it never answers 500.
  - `DbProbe` is a plain Hikari pool of size 1 and is not a `DataSource` bean (`OperationsConfiguration.java` lines 33-37). The wait and query timeouts follow the planned arithmetic.
  - `SingleFlightProbe` keeps the in-flight marker until the probe thread ends, has a 2x backstop, and runs at most 2 daemon threads with a hand-off queue.
- **springdoc:** `persist-authorization` is false, `disable-swagger-default-url` is true, and the servers entry is a relative `/`. The OpenAPI customizer sets the API key scheme on `/api/v1/*` and an empty security list on health.
- **Build checks:** `pom.xml` keeps the JaCoCo 0.80 line floor and Spotless check. I found no skip flag or lowered threshold.
- **Manifest:** the source-manifest paths are all within the Unit's scope.

### Judgement of the developer's reported deviations

1. **Spring MVC 4xx with no catalogue code answers MALFORMED_REQUEST 400:** sound. It avoids a false 500 and logs only the class name.
2. **QuestionBodyLimitFilter uses `ProblemRenderer.write`; `problemJson` keeps the placeholder `-` ID:** sound. The filter path carries the real request ID, and the placeholder is only used for the constant fallback body.
3. **401 `instance` is the caller's own path:** acceptable, see the Minor finding above. It is documentation drift, not a defect.
4. **`disable-swagger-default-url: true`:** sound, and it is required. It removes the foreign public demo URL from the packaged initializer.
5. **`sed -i` edits:** process note only. Nothing to act on.

### Summary

I could not break the access and operations pipeline: the exemption, the filter order, the request ID handling, the no-message logging, the health probes and the springdoc settings match the plan. The named tests pass. One Minor documentation drift remains, so the verdict is READY.
