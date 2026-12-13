# Unit Test Instructions: u5-evaluation

Plan: `code-generation-plan.md` (Steps 1 to 12). Testing Contract: custom. The scorer, percentile and verdict logic (`CitationScorer`, `Percentiles`, `VerdictCalculator`) is tested first (Step 2, shown failing) and implemented second (Step 3). Every other layer is implemented first and then tested.

## Framework setup

- The module is its own Maven project in `evaluation/` and is built with the repository's Maven Wrapper and the `-f evaluation/pom.xml` option. JUnit 5 and AssertJ (no Mockito is required; fakes are plain classes). Surefire runs every `*Test`. There are no `*IT` classes, no Failsafe and no Testcontainers.
- **Fake service.** Tests start the JDK's own `com.sun.net.httpserver.HttpServer` on a free port, with small handlers that can answer, stall before the headers, stall in the middle of a body, redirect, answer a huge body, or hold a library of documents. No test calls a real service or LM Studio.
- **Time.** Timing arithmetic uses an injected fake monotonic clock. Exactly one test (`QuestionRunnerTest`) uses a real delay of about 1 second with a generous tolerance. Stall tests use short limits passed to the client, never the production 30 or 90 seconds.
- **Markers.** Output tests put a sentinel key and marker strings into answers, excerpts and problem details, then assert none appears in any captured output.
- **Data.** The tests that touch the committed samples and cases read them from the class path; fixture samples for the negative cases are generated into JUnit `@TempDir` folders.
- **Prerequisites:** JDK 21 through `JAVA_HOME`. **Docker, a database and LM Studio are not needed** for any module test. Docker Desktop is needed only for the root build in Step 12, and LM Studio plus the running stack only for the recorded verification command and the live run.

## Commands (this unit only, run from the project root, Windows PowerShell)

Every `-D` argument is quoted, because PowerShell splits an unquoted `-Dname=value` at the dot.

1. **Runner readiness** (Step 1):
   ```
   .\mvnw.cmd -f evaluation/pom.xml -q compile
   ```
2. **Scoring tests, Red then Green** (Steps 2 and 3):
   ```
   .\mvnw.cmd -f evaluation/pom.xml -q test "-Dtest=CitationScorerTest,PercentilesTest,VerdictCalculatorTest"
   ```
3. **All module unit tests** (Steps 4 to 10):
   ```
   .\mvnw.cmd -f evaluation/pom.xml -q test
   ```
4. **Module full build, with the coverage floor** (Step 12):
   ```
   .\mvnw.cmd -f evaluation/pom.xml verify
   ```
5. **Service build, proving it is untouched** (Step 12; Docker Desktop required):
   ```
   .\mvnw.cmd verify
   ```
6. **Recorded verification command** (Step 12; Docker Desktop and LM Studio running):
   ```
   powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-unit.ps1
   ```
7. **Live evaluation run** (Step 12; the stack up, LM Studio running with the chat and embedding models loaded, a quiet machine):
   ```
   powershell -NoProfile -ExecutionPolicy Bypass -File scripts/evaluate.ps1
   ```
8. **Regenerate the sample PDFs** (only when a sample's authored text changes; Step 5):
   ```
   java -cp evaluation/target/evaluation-runner.jar dev.docassistant.evaluation.samples.SampleGenerator evaluation/src/main/resources/samples
   ```

On Linux or macOS, use `./mvnw` with the same arguments and `scripts/evaluate.sh`.

## Expected coverage targets

- **Module floor:** 80% line coverage (JaCoCo, team Testing Posture), enforced by command 4 on the module's own tests. Command 3 does not judge it. If command 4 exits non-zero only on the JaCoCo check with every test passing, record that as a coverage note, not a test failure. Never lower the threshold.
- **Service floor:** unchanged. Command 5 measures it on the full service suite; this Unit adds no service code.
- **Focus areas:** full branch coverage of `CitationScorer`, `Percentiles`, `VerdictCalculator`, `LibrarySession` (delete only uploaded), the client's deadline handling and `TopLevelGuard`.

## Test quality rules

- Every test class covers the happy path and at least two error or edge cases.
- No test passes regardless of the implementation. Concurrency and timing tests use latches, fake clocks and exact assertions, never sleeps alone.
- No test writes outside JUnit `@TempDir`. No test sends a request to a real service or LM Studio.
- The failing output of the Step 2 tests is recorded before Step 3 starts.
