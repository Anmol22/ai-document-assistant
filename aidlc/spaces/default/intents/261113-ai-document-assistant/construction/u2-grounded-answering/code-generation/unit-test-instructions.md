# Unit Test Instructions: u2-grounded-answering

Plan: `code-generation-plan.md` (Steps 1–13). Testing Contract: custom. Tests are written first for reply interpretation and citations (`ReplyInterpreterTest`, `CitationAssemblerTest`). Every other layer is implemented first, then tested.

## Framework setup

- The u1 setup is unchanged: JUnit 5, Mockito and AssertJ (`spring-boot-starter-test`); Testcontainers with `pgvector/pgvector:0.8.7-pg17` for `*IT`; Surefire runs `*Test` and Failsafe runs `*IT`.
- Prerequisites: JDK 21 through `JAVA_HOME`, which the Maven Wrapper uses, and **Docker Desktop running** for `*IT`. LM Studio is **not** needed: every test fakes it, with `FakeModelGateway` or the JDK `HttpServer` stub.

## Commands (this unit only, run from the project root, Windows)

1. **Runner readiness** (Step 1, before the first Red step):
   ```
   .\mvnw.cmd -q test -Dtest=CitationAssemblerTest,PromptBuilderTest -Dsurefire.failIfNoSpecifiedTests=false
   ```
2. **Test-first reply interpretation and citations** (Steps 2–3):
   ```
   .\mvnw.cmd -q test -Dtest=ReplyInterpreterTest,CitationAssemblerTest -Dsurefire.failIfNoSpecifiedTests=false
   ```
3. **All u2 unit tests:**
   ```
   .\mvnw.cmd -q test -Dtest=ReplyInterpreterTest,CitationAssemblerTest,PromptBuilderTest,QuestionValidatorTest,QuestionBodyLimitFilterTest,QuestionAnsweringTest,QuestionControllerTest,ModelGatewayTest,ProblemHandlerTest,DocumentLibraryTest -Dsurefire.failIfNoSpecifiedTests=false
   ```
4. **u2 integration tests** (Docker Desktop required). This command runs on its own because `verify` also runs the coverage check:
   ```
   .\mvnw.cmd verify -Dtest=ReplyInterpreterTest,CitationAssemblerTest,PromptBuilderTest,QuestionValidatorTest,QuestionBodyLimitFilterTest,QuestionAnsweringTest,QuestionControllerTest,ModelGatewayTest,ProblemHandlerTest,DocumentLibraryTest -Dit.test=KnowledgeIndexIT,DocumentReadinessIT,QuestionFlowIT,PromptInjectionIT,LogSafetyIT -Dsurefire.failIfNoSpecifiedTests=false
   ```

On Linux or macOS, use `./mvnw` with the same arguments.

## Expected coverage targets

- **Project floor:** 80% line coverage (JaCoCo, team Testing Posture). Build and Test measures it on the full suite. Command 4 runs JaCoCo's check on u2's selection only. If it exits non-zero only on the JaCoCo check with every selected test passing, record that as a coverage note, not a test failure. Never lower the threshold.
- **Test-first area:** `ReplyInterpreter` aims for full branch coverage of BR8.2–BR8.6 and the NFR3.3 grammar table.

## Mocking and stubbing

- **LM Studio:**
  - Unit and flow tests use `FakeModelGateway`, which gives deterministic 768-length vectors, a scripted `ChatReply` (text and finish reason), scripted failures (`ModelUnavailableException` by kind, `ModelBusyException`) and call counters.
  - `ModelGatewayTest` uses the JDK `HttpServer` stub for real timeouts, the queue and fairness. It configures short timeouts (100–500 ms) so the tests stay fast.
- **Compromised model:** `PromptInjectionIT` uses a fake whose reply depends on the prompt containing the planted instruction.
- **Database:**
  - Unit tests mock `DocumentRepository` and `KnowledgeIndex`.
  - `*IT` use the real pgvector container with Flyway.
  - The 20,000-chunk seed in `KnowledgeIndexIT` uses a batch insert of synthetic unit vectors, generated from a fixed seed so results are deterministic.
- **Time:** durations are asserted only as upper bounds, never exact values.

## Test data

- Synthetic text and vectors only. `samples/skeleton-sample.pdf` is reused where a real PDF is needed. No confidential documents (team rule).
- **Sentinels** for log safety: `SENTINEL-Q-u2`, `SENTINEL-C-u2`, `SENTINEL-R-u2`.
- Every test class covers the happy path and at least two error or edge cases.
