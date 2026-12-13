# Unit Test Instructions: u4-access-operations

Plan: `code-generation-plan.md` (Steps 1 to 13). Testing Contract: custom. u4 has no citation or page-mapping logic, so every layer is implemented first and then tested. The existing key-filter and error-handler tests keep their intent; only the expected `401` body changes.

## Framework setup

- The u1 to u3 setup is unchanged: JUnit 5, Mockito and AssertJ (`spring-boot-starter-test`); Testcontainers with `pgvector/pgvector:0.8.7-pg17` for `*IT`; Surefire runs `*Test` and Failsafe runs `*IT`; ArchUnit for `ArchitectureTest`.
- **Time and timeouts.** Probe tests use an injected fake clock and short limits (for example a 200 ms probe timeout and a 1 s cache window), so no test waits for a real 2 s or 10 s. A hung probe is a stub that blocks on a latch.
- **Stubs.** LM Studio is a JDK `HttpServer` stub, as in the u1 to u3 gateway tests. The log checks capture output with a Logback list appender.
- **Markers.** Log and error tests put distinct marker strings in the question, the document text, the file name, the API key and an exception message, then assert none appears in any response or captured log line.
- **Prerequisites:** JDK 21 through `JAVA_HOME`, and **Docker Desktop running** for `*IT`. LM Studio is **not** needed for any test in this Unit; it is needed only for the recorded verification command in Step 13.

## Commands (this unit only, run from the project root, Windows PowerShell)

Every `-D` argument is quoted, because PowerShell splits an unquoted `-Dname=value` at the dot.

1. **Runner readiness** (Step 1):
   ```
   .\mvnw.cmd -q test "-Dtest=ApiKeyFilterTest,ProblemHandlerTest,StartupChecksTest,ModelGatewayTest" "-Dsurefire.failIfNoSpecifiedTests=false"
   ```
2. **All u4 unit tests:**
   ```
   .\mvnw.cmd -q test "-Dtest=HealthPropertiesTest,ProblemRendererTest,ProblemHandlerTest,RequestIdFilterTest,ExemptionPolicyTest,ApiKeyFilterTest,ModelGatewayTest,HealthStatusAggregatorTest,SingleFlightProbeTest,DbProbeTest,LmStudioProbeTest,HealthTransitionLoggerTest,HealthControllerTest,ComposeFileTest,ArchitectureTest" "-Dsurefire.failIfNoSpecifiedTests=false"
   ```
3. **u4 integration tests** (Docker Desktop required). This command runs on its own because `verify` also runs the coverage check:
   ```
   .\mvnw.cmd verify "-Dtest=HealthPropertiesTest,ProblemRendererTest,ProblemHandlerTest,RequestIdFilterTest,ExemptionPolicyTest,ApiKeyFilterTest,ModelGatewayTest,HealthStatusAggregatorTest,SingleFlightProbeTest,DbProbeTest,LmStudioProbeTest,HealthTransitionLoggerTest,HealthControllerTest,ComposeFileTest,ArchitectureTest" "-Dit.test=AccessOperationsIT,ApiDocsIT,ApiKeyContainerIT,LogSafetyIT" "-Dsurefire.failIfNoSpecifiedTests=false"
   ```
4. **Full build** (Step 13):
   ```
   .\mvnw.cmd verify
   ```
5. **Recorded verification command** (Step 13; Docker Desktop and LM Studio running):
   ```
   powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-unit.ps1
   ```

On Linux or macOS, use `./mvnw` with the same arguments; the quotes are harmless there.

## Expected coverage targets

- **Project floor:** 80% line coverage (JaCoCo, team Testing Posture). Command 4 measures it on the full suite. Command 3 runs JaCoCo's check on u4's selection only. If it exits non-zero only on the JaCoCo check with every selected test passing, record that as a coverage note, not a test failure. Never lower the threshold.
- **Focus areas:** aim for full branch coverage of `ExemptionPolicy`, `RequestIdFilter`, `HealthStatusAggregator`, `SingleFlightProbe` and the catch-all in `ProblemHandler`.

## Test quality rules

- Every test class covers the happy path and at least two error or edge cases.
- No test passes regardless of the implementation. Concurrency tests use latches and assert exact call counts, never sleeps alone.
- No test reads or writes outside JUnit `@TempDir` or the Testcontainers database. No test sends a request to a real LM Studio.
