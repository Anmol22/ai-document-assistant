# Code Summary: u3-ingestion-lifecycle

All 13 steps of `code-generation-plan.md` are built and ticked. The final `.\mvnw.cmd verify` is green: 354 unit tests and 66 integration tests, 0 failures, line coverage 93.83% (floor 80%).

## Files

### Created: main code
- `src/main/java/dev/docassistant/gateway/RetryProfile.java`
- `src/main/java/dev/docassistant/documents/`: `UploadStore.java`, `UploadStorageException.java`, `UploadMissingException.java`, `UploadRejectedException.java`, `DuplicateDocumentException.java`
- `src/main/java/dev/docassistant/ingestion/`: `ExtractionLimits.java`, `ExtractionLimitException.java`, `ExtractionCancelledException.java`, `PdfSignature.java`, `IngestionWebConfiguration.java`, `DocumentLifecycle.java`, `IngestionStatus.java`, `IngestionQueue.java`, `StartupRecovery.java`
- `src/main/resources/db/migration/V2__active_content_hash_unique.sql`
- `docs/adr/0006-pdf-extraction-limits.md`

### Created: tests
- `src/test/java/dev/docassistant/MigrationIT.java`
- `src/test/java/dev/docassistant/documents/`: `UploadStoreTest.java`, `UploadValidationIT.java`, `DuplicateUploadIT.java`, `LibraryIT.java`
- `src/test/java/dev/docassistant/ingestion/`: `IngestionPropertiesTest.java`, `PdfSignatureTest.java`, `IngestionTest.java`, `IngestionQueueTest.java`, `FakeDocumentLifecycle.java`, `IngestionLogEventsTest.java`, `StartupRecoveryIT.java`, `IngestionLifecycleIT.java`

### Modified: main code
- `ingestion/`: `IngestionProperties`, `IngestionConfiguration`, `Ingestion`, `IngestionResult`, `PdfPageExtractor`
- `documents/`: `Document`, `DocumentResponse`, `DocumentRepository`, `DocumentLibrary`, `DocumentController`, `DocumentsConfiguration`. The `ingestionExecutor` was removed and an `UploadStore` bean added.
- `gateway/`: `ModelGateway`, `LmStudioModelGateway`
- `operations/`: `ErrorCode`, `ProblemHandler`
- `startup/StartupChecks`
- `src/main/resources/application.yml`, `docker-compose.yml` (`mem_limit: 1536m`), `.env.example`, `scripts/smoke.ps1`, `scripts/smoke.sh`

### Modified: tests
- `support/`: `FakeModelGateway`, `PostgresIntegrationTest`, `ApiCalls`
- `fixtures/SamplePdfGenerator`
- `ingestion/PdfPageExtractorTest`, with the u1 expectations unchanged
- `gateway/ModelGatewayTest`, `operations/ProblemHandlerTest`, `startup/StartupChecksTest`
- `documents/DocumentLibraryTest`, `documents/DocumentControllerTest`
- `DocumentFlowIT`, `LogSafetyIT`, `QuestionFlowIT`, `index/KnowledgeIndexIT`

### Deleted
None. `.gitignore` and `.mcp.json` were not touched. No stray `CON` file appeared.

## Key implementation decisions
- **Upload order.** Checks run in a fixed order: missing or empty file, size, the `%PDF-` signature, stream SHA-256, a duplicate pre-check, then the `pending` insert. A `DuplicateKeyException` on `documents_active_hash_uq` returns `409` with the winner's ID; if the winner has already gone, the insert is retried once. Next the file moves to `<uploadTempDir>/<uuid>.pdf`; on failure the row is deleted and the response is `500 INTERNAL_ERROR`. Last, the ID is enqueued.
- **Extraction.** PDFBox `Loader.loadPDF(File)` and our own every-page loop, using Spring AI's `PDFLayoutTextStripperByArea` with the same region and formatter as `handleSinglePage`. Each page checks cancellation and the deadline before it is extracted, so blank pages are checked too. The page limit is applied before any text is extracted, and the character limit as a running total.
- **Watchdog trigger.** This differs from the plan, which had a single `Future.get(extractionTimeout)`. That call would have killed long but healthy embedding runs. The watchdog instead fires when the run sends no progress signal for `extraction-timeout`; every `stillWanted` call counts, and there is one per page and one per embedding batch. A hung parse or page still trips it, and the per-page deadline still caps extraction at 5 minutes. ADR-0006 records this.
- **Abandoned-thread cap.** Each worker has at most one abandoned extraction thread. The worker waits for it *before* claiming the next document, so that document stays `pending` (infrastructure-specification §1). The plan's pseudo-code put the wait after the claim. `stuck` is set after one more timeout and clears when the thread exits.
- **Worker frame.** The claim is inside `try`/`finally`; a `Throwable` leads to `markFailed(INTERRUPTED)`; an `Error` is rethrown and a replacement worker starts; the temporary file is deleted in `finally`.
- **Bean cycle.** `IngestionQueue` resolves its `DocumentLifecycle` lazily through `ObjectProvider` when it starts. The `documents` and `ingestion` packages still depend on each other at package level (`UploadStore` and `Document.FailureReason` in one direction, the port in the other). No architecture rule forbids it.
- **`IngestionStatus.active`.** Computed as outstanding documents minus queued ones, so a document taken off the queue but not yet started still counts as active.
- **`UploadStorageException`.** It is a `CatalogueException` with `INTERNAL_ERROR`, rendered by the existing handler. `ProblemHandler` reads `ingestion.max-upload-size` to name the limit in the container-level `413`.
- **Retry profiles.** `INGESTION` retries connection errors and 5xx. `QUERY` retries connection errors only. 429, other 4xx, timeouts and malformed replies are never retried.

## Test coverage summary

| Command | Result |
|---|---|
| Step 1 runner readiness: `.\mvnw.cmd -q test "-Dtest=PdfPageExtractorTest,PageChunkerTest,DocumentLibraryTest" "-Dsurefire.failIfNoSpecifiedTests=false"` (before changes) | 32 tests passed |
| u3 unit selection (`-Dtest=IngestionPropertiesTest,...,DocumentControllerTest`) | 147 tests run, 1 error from a test that re-stubbed a throwing mock with `when(...)`. The test was fixed to use `doThrow`, and the re-run passed. |
| Step 13: `.\mvnw.cmd spotless:apply` then `.\mvnw.cmd verify` | BUILD SUCCESS: Surefire 354/0 failures; Failsafe 66/0 failures |

- **Integration tests:** MigrationIT 4, StartupRecoveryIT 3, UploadValidationIT 6, DuplicateUploadIT 4, IngestionLifecycleIT 8, LibraryIT 4, DocumentFlowIT 6, LogSafetyIT 3, KnowledgeIndexIT 9, QuestionFlowIT 7, PromptInjectionIT 4, DocumentReadinessIT 5, ApiKeyContainerIT 3.
- **JaCoCo:** 1,672 lines covered, 110 missed, so 93.83% line coverage. By package, `ingestion` is 95.4% and `documents` 93.0%.

## Tests written but not executed
None. Every test written was run in the final `verify`. Commands 2 and 3 of `unit-test-instructions.md` were not run separately, because the full `verify` covers both.

Not part of this stage, as planned: the live-stack smoke run (it needs Docker Compose and LM Studio), and the peak-heap and 50 MB upload timing measurements. Build and Test does both.

## Deviations from the plan
- **Watchdog.** It triggers on missing progress rather than on total run time, and the abandoned-thread wait comes before the claim (see Key implementation decisions).
- **`LogSafetyIT`.** Its "INGESTION retry" path can't produce a real retry against the fake gateway, so retry and failure log safety, sentinel included, is asserted in `ModelGatewayTest` against the HTTP stub. The page-limit path uses a 2,001-page PDF against the default limit.
- **`IngestionLifecycleIT` "503 ×3".** At integration level it is simulated as `ModelUnavailableException(HTTP_STATUS)`. The exact three calls on 503 are asserted in `ModelGatewayTest`.
- **`document.*` log events.** They are asserted in `DocumentLibraryTest`. `IngestionLogEventsTest` covers the ingestion and recovery events, and `ModelGatewayTest` the `model.embed.*` events.
- **Existing tests changed to match V2.** `KnowledgeIndexIT` and `QuestionFlowIT` now use one hash per active row. `LogSafetyIT`'s unreadable case now starts with `%PDF-`, because a non-PDF now gets `415`.
- **Smoke scripts.** A `409` caused by a sample left behind by an earlier run reuses `existingDocumentId`. The scripts then list the documents and delete the sample (`204`).
- **`.env.example`.** It sets `INGESTION_UPLOAD_TEMP_DIR=/tmp/docassistant-uploads`, the container default, with a note to remove the line when running the jar on the host.
- **Integration tests.** They share one upload directory per test JVM, because Spring's cached contexts outlive a per-class `@TempDir`.
