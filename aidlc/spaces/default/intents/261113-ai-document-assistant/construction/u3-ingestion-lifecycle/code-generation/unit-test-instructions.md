# Unit Test Instructions: u3-ingestion-lifecycle

Plan: `code-generation-plan.md` (Steps 1–13). Testing Contract: custom. u3 has no citation or page-mapping logic of its own, so every layer is implemented first and then tested. The u1 page-mapping expectations in `PdfPageExtractorTest` must stay unchanged.

## Framework setup

- The u1 setup is unchanged: JUnit 5, Mockito and AssertJ (`spring-boot-starter-test`); Testcontainers with `pgvector/pgvector:0.8.7-pg17` for `*IT`; Surefire runs `*Test` and Failsafe runs `*IT`.
- **Sample PDFs** come from `fixtures/SamplePdfGenerator` (PDFBox) at test time: blank pages, a text-heavy page, an encrypted variant and a truncated file. No binary is committed.
- **Speed.** Tests set the limits low (for example 3 pages, 500 characters, a passed deadline) and the upload limit to 1 MB. No test waits for the 5 min timeout or uploads 50 MB.
- **Prerequisites:** JDK 21 through `JAVA_HOME`, and **Docker Desktop running** for `*IT`. LM Studio is **not** needed: every test fakes it, with `FakeModelGateway` or the JDK `HttpServer` stub.

## Commands (this unit only, run from the project root, Windows PowerShell)

Every `-D` argument is quoted, because PowerShell splits an unquoted `-Dname=value` at the dot.

1. **Runner readiness** (Step 1):
   ```
   .\mvnw.cmd -q test "-Dtest=PdfPageExtractorTest,PageChunkerTest,DocumentLibraryTest" "-Dsurefire.failIfNoSpecifiedTests=false"
   ```
2. **All u3 unit tests:**
   ```
   .\mvnw.cmd -q test "-Dtest=IngestionPropertiesTest,ProblemHandlerTest,ModelGatewayTest,UploadStoreTest,PdfSignatureTest,PdfPageExtractorTest,IngestionTest,IngestionQueueTest,DocumentLibraryTest,DocumentControllerTest,IngestionLogEventsTest" "-Dsurefire.failIfNoSpecifiedTests=false"
   ```
3. **u3 integration tests** (Docker Desktop required). This command runs on its own because `verify` also runs the coverage check:
   ```
   .\mvnw.cmd verify "-Dtest=IngestionPropertiesTest,ProblemHandlerTest,ModelGatewayTest,UploadStoreTest,PdfSignatureTest,PdfPageExtractorTest,IngestionTest,IngestionQueueTest,DocumentLibraryTest,DocumentControllerTest,IngestionLogEventsTest" "-Dit.test=MigrationIT,StartupRecoveryIT,UploadValidationIT,DuplicateUploadIT,IngestionLifecycleIT,LibraryIT,DocumentFlowIT,LogSafetyIT" "-Dsurefire.failIfNoSpecifiedTests=false"
   ```
4. **Full build** (Step 13):
   ```
   .\mvnw.cmd verify
   ```

On Linux or macOS, use `./mvnw` with the same arguments; the quotes are harmless there.

## Expected coverage targets

- **Project floor:** 80% line coverage (JaCoCo, team Testing Posture). Command 4 measures it on the full suite. Command 3 runs JaCoCo's check on u3's selection only. If it exits non-zero only on the JaCoCo check with every selected test passing, record that as a coverage note, not a test failure. Never lower the threshold.
- **Focus areas:** aim for full branch coverage of `PdfSignature`, `UploadStore.pathFor`, the `IngestionQueue` worker frame, and the `RetryProfile` predicates.

## Test quality rules

- Every test class covers the happy path and at least two error or edge cases.
- No test passes regardless of the implementation. Concurrency tests use latches and assert exact call counts, never sleeps alone.
- No test reads or writes outside JUnit `@TempDir` or the Testcontainers database.
