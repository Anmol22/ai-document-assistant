# Code Generation Plan: u3-ingestion-lifecycle

## Summary

- Builds: a robust ingestion lifecycle and library management.
  - **Upload checks:** a missing or empty file, oversize, the `%PDF-` signature, and duplicates. A database rule stops two identical uploads from both being accepted.
  - **Temporary files:** uploaded bytes wait in a server-named temporary file, and the queue holds document IDs only.
  - **Ingestion:** batched embeddings that can be cancelled, with an `INGESTION` retry profile (connection errors and 5xx).
  - **Hostile-PDF limits:** pages, characters and time, plus a watchdog.
  - **Recovery and library:** startup recovery and sweep, plus list and delete.
- Touches:
  - `src/main/java/dev/docassistant/{documents,ingestion,gateway,operations,startup}/**`
  - `src/main/resources/application.yml` and `src/main/resources/db/migration/V2__active_content_hash_unique.sql`
  - `docker-compose.yml`, `.env.example`, `docs/adr/0006-pdf-extraction-limits.md`
  - `scripts/smoke.ps1` and `scripts/smoke.sh`
  - tests under `src/test/java/dev/docassistant/**`
- Tests: about 70 new or changed tests. Unit tests per component, plus Testcontainers integration tests for:
  - the migration and the duplicate race;
  - delete during processing;
  - startup recovery;
  - list;
  - extended log safety.

  Sample PDFs are generated in the tests with PDFBox. No new binary is committed.

Inputs:
- `construction/u3-ingestion-lifecycle/functional-design/`: `functional-spec.md` (WF-U, WF-I, WF-S, WF-L), `rules.md` (BR11.1–BR15.5) and `entities.md`.
- `construction/u3-ingestion-lifecycle/nfr-requirements/`: all six files.
- `construction/u3-ingestion-lifecycle/nfr-design/`: all six files (Q1 = A: the extraction limits).
- `construction/u3-ingestion-lifecycle/infrastructure-design/`: `infrastructure-specification.md`, `monitoring-design.md` and `cicd-pipeline.md`.
- `inception/contract-design/contract-summary.md` (C1–C5), `inception/units-generation/unit-of-work.md` (U3) and `inception/requirements-analysis/requirements.md` (FR1, FR2, FR3, NFR2, NFR5–NFR8, NFR12).
- Stories: US2.3–US2.9 and US3.1–US3.3.

**Testing order (team Testing Contract, custom):** u3 has no citation or page-mapping logic, so every layer is implemented first and then its tests are written and run. The u1 page-mapping tests (`PdfPageExtractorTest`) must stay green unchanged in their expectations (Step 5).

**Review notes carried into this plan.** The functional-design, NFR-requirements, NFR-design and infrastructure-design reviews were all READY with open findings. This plan resolves them:

| From | Finding | Resolved in |
|---|---|---|
| NFR design, Major | `toDocument` isn't called for pages without text, so the per-page checks would skip scanned pages | Step 5: our own page loop runs the checks on **every** page. A test with 50 blank pages is cancelled mid-extraction |
| NFR design, Major; infra, Minor | Heap against the watchdog and concurrency | Steps 2 and 7: concurrency `1..2`; at most one abandoned extraction thread **per worker**, and the worker waits while its own is alive; `mem_limit: 1536m` in compose; a startup WARN when concurrency is 2 |
| Infra, Major | No interface for "ingestion stuck" before u4 | Step 7: `IngestionQueue.status()` returns `IngestionStatus(queued, active, abandoned, stuck)` as a C3 addition for u4's health check. Until then: the WARN log and `pending` in the list. The stuck state clears itself when the thread exits |
| NFR design, Minor | Signature changes labelled additive; C5 retry amendment | Steps 3 and 6 list every caller. ADR-0006 records the C3 signature changes and the C5 amendment (5xx retried for ingestion batches) |
| NFR design, Minor | Claim outside the frame; skipped document's file | Step 7: the claim is inside `try`/`finally`, so the file is deleted on the skip path. Delete also removes the file (Step 8) |
| NFR design, Minor | 181 s cancellation bound inconsistent | ADR-0006: 60 s for a timeout (not retried), up to about 181 s only for three slow 5xx replies |
| Infra, Minor | Rollback against `V2` unverified | Step 2 checks that Flyway's default `ignoreMigrationPatterns` (`*:future`) lets the previous image start. ADR-0006 notes that on the previous image a duplicate upload gives `500`, not `409`. That is accepted for a rollback window |
| Infra, Minor | Heap figures unmeasured | Build and Test records peak heap (`docker stats` plus the `jvm.memory` log at the end of a 800-page ingestion) |
| NFR requirements, Major | Mixed memory budget; parsing limits | Steps 5 and 7, as in the NFR design |
| NFR requirements, Minor | Multipart spool location | Step 2: `MultipartConfigElement` inside `uploadTempDir/multipart` |
| Functional design, Minor | BR13.1 says "path"; the queue holds IDs | The queue holds `UUID`s (Step 7) |

**Deviations from the design documents, decided here:**
- **Parsing.** `PdfPageExtractor` parses with PDFBox `Loader.loadPDF(File)` from the temporary file instead of Spring AI's `PagePdfDocumentReader` over the bytes. The page text still comes from Spring AI's `PDFLayoutTextStripperByArea`, with the same region and the same `ExtractedTextFormatter` as `handleSinglePage`, so the extracted text is identical. PDFBox reads the file through a buffered random-access reader instead of loading it whole, which is lower than the NFR design's heap estimate.
- **Batch size.** Ingestion uses the existing `gateway.embedding-batch-size` (32) rather than a new `ingestion.embed-batch-size`. The functional spec says "no new setting" for batching. `IngestionConfiguration` passes the value in.

## Steps

- [x] **Step 1: Runner readiness.** Run `.\mvnw.cmd -q test "-Dtest=PdfPageExtractorTest,PageChunkerTest,DocumentLibraryTest" "-Dsurefire.failIfNoSpecifiedTests=false"` on the current code. It must pass, and its result goes in the summary.

- [x] **Step 2: Configuration, migration and error codes** (BR11.2, BR12.3; NFR5.3, NFR5.8, NFR6.9, NFR7.6, NFR7.9; infrastructure-specification §1–§5)
  - Extend `IngestionProperties` and validate each setting in the record constructor, so a bad value fails startup and the error names the setting:

    | Setting | Type | Default | Validation |
    |---|---|---|---|
    | `maxUploadSize` | `DataSize` | `50MB` | > 0 |
    | `uploadTempDir` | `Path` | `${java.io.tmpdir}/docassistant-uploads` | — |
    | `concurrency` | `int` | 1 | 1..2 (was ≥ 1) |
    | `maxPages` | `int` | 2000 | > 0 |
    | `maxExtractedChars` | `long` | 20000000 | > 0 |
    | `extractionTimeout` | `Duration` | `5m` | > 0 |

    Environment variables: `INGESTION_MAX_UPLOAD_SIZE`, `INGESTION_UPLOAD_TEMP_DIR`, `INGESTION_MAX_PAGES`, `INGESTION_MAX_EXTRACTED_CHARS` and `INGESTION_EXTRACTION_TIMEOUT`.
  - Add `ingestion/IngestionWebConfiguration`, a `MultipartConfigElement` bean with:
    - `location` = `uploadTempDir/multipart`, created if missing;
    - `maxFileSize` = `maxUploadSize`;
    - `maxRequestSize` = `maxUploadSize` + 1 MB;
    - `fileSizeThreshold` = 0.

    Replace the `# u3 raises it` comment in `application.yml`.
  - When `concurrency` is 2, `StartupChecks` logs one WARN: `ingestion.concurrency=2 needs about 2.2 GB container memory`.
  - Add `V2__active_content_hash_unique.sql`:
    - `CREATE UNIQUE INDEX documents_active_hash_uq ON documents (content_hash) WHERE status IN ('pending','processing','ready')`;
    - `CREATE INDEX documents_uploaded_at_idx ON documents (uploaded_at DESC, id)`;
    - `ALTER TABLE documents ADD COLUMN chunk_count int NULL`.
  - Extend `ErrorCode` with `MISSING_FILE` (400), `EMPTY_UPLOAD` (400), `FILE_TOO_LARGE` (413), `UNSUPPORTED_MEDIA_TYPE` (415), `DUPLICATE_DOCUMENT` (409) and `INTERNAL_ERROR` (500). Each has a fixed title and detail, except two:
    - the `FILE_TOO_LARGE` detail names the limit in MB;
    - `DUPLICATE_DOCUMENT` carries an `existingDocumentId` property.

    In `ProblemHandler`:
    - `MaxUploadSizeExceededException` → `413`;
    - `MissingServletRequestPartException` for `file` → `MISSING_FILE`;
    - `UploadStorageException` → `500 INTERNAL_ERROR`.

    Messages from causes are never rendered.
  - `docker-compose.yml`: add `mem_limit: 1536m` to `app`, with a comment pointing at infrastructure-specification §1.
  - Tests:
    - `IngestionPropertiesTest`: defaults, and each invalid value (concurrency 0 and 3, non-positive limits).
    - `ProblemHandlerTest` cases for the new codes, with no file name in any body.
    - `MigrationIT`: `V1`+`V2` on an empty database; the index exists and is partial; inserting two active rows with the same hash fails with `23505`; a `failed` row with that hash is allowed.
    - `MigrationIT` also checks that Flyway with only `V1` on its path, on a database where `V2` is applied, validates without error (the rollback case).

- [x] **Step 3: Model gateway retry profiles** (BR13.6; NFR8.13, NFR12.11–NFR12.13; reliability-design §5)
  - Add `gateway/RetryProfile { INGESTION, QUERY }`. `ModelGateway.embed(List<String> texts, RetryProfile profile)` replaces `embed(List<String>)`.
  - `LmStudioModelGateway`: the existing retry loop takes a predicate from the profile.
    - `INGESTION` retries `CONNECTION` and `HTTP_STATUS` 500–599.
    - `QUERY` retries `CONNECTION` only.
    - 429, other 4xx, `TIMEOUT` and `MALFORMED` are never retried.
    - `embedQuery` uses `QUERY`, and `probeEmbeddingDimension` uses `QUERY`.
  - Logs: `model.embed.retry attempt= kind=connection|http_5xx profile=` (WARN) and `model.embed.failed kind= profile= attempts=` (WARN).
  - Callers updated in this change: `Ingestion` (Step 6), `support/FakeModelGateway` (gains a per-call script and records the profile), and every test that calls `embed`.
  - Extend `ModelGatewayTest` against the JDK `HttpServer` stub:
    - `INGESTION`: 503 then 200 succeeds in 2 calls; 503 ×3 fails in 3 calls; 429 fails in 1 call; 400 fails in 1 call.
    - A read timeout fails in 1 call.
    - `QUERY` with 503 fails in 1 call.
    - The backoff delays are 200 and 400 ms within tolerance, on an injected sleeper.
    - The log lines have the right kind and profile.

- [x] **Step 4: Upload store** (BR11.4, BR13.1, BR13.2, BR14.2; NFR2.5, NFR7.5; security-design §1, §3)
  - Add `documents/UploadStore`:
    - `Path pathFor(UUID)`, which resolves `<dir>/<id>.pdf` and checks that the normalised path starts with the normalised directory;
    - `void moveIn(MultipartFile, UUID)`, which calls `transferTo(pathFor(id))`;
    - `Path open(UUID)`, which throws `UploadMissingException` when the file is absent;
    - `void delete(UUID)`, idempotent, logs failures by class name only, never throws;
    - `SweepResult sweep()`, which deletes every regular file under the directory and `multipart/`, recursively, and returns the counts deleted and failed;
    - `void ensureDirectories()`, which creates both directories with POSIX `rwx------` where supported.
  - Add `UploadStorageException`, with a constant message.
  - `UploadStoreTest` (JUnit `@TempDir`):
    - the file names `../../etc/passwd.pdf`, `CON.pdf`, `a/b.pdf` and a 300-character name never reach a path (`pathFor` takes only a UUID);
    - move, open and delete;
    - delete twice;
    - sweep counts, including nested multipart leftovers;
    - opening a missing file throws `UploadMissingException`.

- [x] **Step 5: PDF extraction with limits** (BR13.4, BR13.5; NFR7.7, NFR7.8; performance-design §3–§4; NFR-design review Major 1)
  - Add `ingestion/PdfSignature.matches(InputStream)`, which reads at most 1,024 bytes and looks for `%PDF-`.
  - Rewrite `PdfPageExtractor.extract(Path pdf, ExtractionLimits limits, BooleanSupplier stillWanted, Instant deadline)`:
    - `Loader.loadPDF(file)`. Any exception, including encryption, becomes `UnreadablePdfException`.
    - If `getNumberOfPages() > maxPages`, throw `ExtractionLimitException(PAGES)` before any text is extracted.
    - For **every** page, before extracting it, check `stillWanted` (throw `ExtractionCancelledException`) and the deadline (throw `ExtractionLimitException(TIME)`).
    - Extract each page with one reused `PDFLayoutTextStripperByArea`, using the page region and formatter exactly as Spring AI's `handleSinglePage` does, then `normalise`.
    - Add the page's length to a running total. If the total exceeds `maxExtractedChars`, throw `ExtractionLimitException(CHARACTERS)`.
    - Close the document in `finally`.
    - Page numbering is unchanged: physical page `i` is page `i + 1`, and pages without text still count.
  - Add `record ExtractionLimits(int maxPages, long maxChars, Duration timeout)`, `ExtractionLimitException(Limit limit)` with `enum Limit {PAGES, CHARACTERS, TIME}`, and `ExtractionCancelledException`.
  - Change `fixtures/SamplePdfGenerator` to add blank pages, a text-heavy page and an encrypted variant (`StandardProtectionPolicy`). These are generated at test time.
  - `PdfPageExtractorTest`:
    - All existing u1 expectations are unchanged: page numbers, text, the page count with blank pages, and corrupt input.
    - New cases:
      - 4 pages with `maxPages: 3` gives `PAGES`, raised before the text check, using a counting `stillWanted`;
      - a text-heavy sample with `maxChars: 500` gives `CHARACTERS`;
      - an already-passed deadline gives `TIME`;
      - 50 blank pages with `stillWanted` going false after 10 checks gives `ExtractionCancelledException`, with exactly 11 checks (resolves Major 1);
      - an encrypted sample gives `UnreadablePdfException`;
      - a truncated file gives `UnreadablePdfException`.
  - `PdfSignatureTest`: a renamed `.docx` (ZIP header), a PNG, the signature at 0, at 900 and at 1,100, and an empty stream.

- [x] **Step 6: Ingestion with batches and cancellation** (BR13.4, BR13.6, BR13.7, BR15.4; NFR6.8)
  - `Ingestion.process(UUID documentId, Path pdf, String fileName, BooleanSupplier stillWanted, Instant deadline)`:
    - extract (Step 5), then chunk (unchanged);
    - before each batch of `embeddingBatchSize` texts, check `stillWanted` and return `Cancelled`;
    - call `gateway.embed(batch, INGESTION)`.
  - `IngestionResult` becomes sealed `Ready(pageCount, chunks) | Failed(Reason) | Cancelled(Phase)`:
    - `Reason` is `UNREADABLE_PDF`, `NO_EXTRACTABLE_TEXT` or `EMBEDDING_UNAVAILABLE`, plus `limit` when a limit was hit;
    - `Phase` is `EXTRACTING` or `EMBEDDING`.

    `ModelUnavailableException` is mapped to `Failed(EMBEDDING_UNAVAILABLE)` here.
  - `IngestionConfiguration` passes `gateway.embedding-batch-size` and the limits.
  - Callers updated in this change: `DocumentLibrary` (Steps 7 and 8) and `DocumentFlowIT`.
  - `IngestionTest` with the fake gateway:
    - 70 chunks in 3 batches gives `Ready`;
    - `stillWanted` false before batch 2 gives `Cancelled(EMBEDDING)` after exactly 1 embed call;
    - a gateway failure gives `Failed(EMBEDDING_UNAVAILABLE)`;
    - blank pages only give `Failed(NO_EXTRACTABLE_TEXT)`;
    - each limit gives `Failed(UNREADABLE_PDF, limit)`;
    - every embed call uses profile `INGESTION`;
    - a vector-count mismatch throws.

- [x] **Step 7: Ingestion queue, worker frame and watchdog** (BR13.2, BR13.3, BR13.8, BR15.3; NFR5.5, NFR6.7, NFR6.9; reliability-design §1, §3; infrastructure-specification §1)
  - Add `ingestion/IngestionQueue`, a `SmartLifecycle` started after `StartupRecovery`:
    - It owns a `LinkedBlockingQueue<UUID>` and `concurrency` platform threads `ingest-<n>`.
    - Each worker has a single-thread daemon extraction executor `pdf-extract-<n>`.
    - Its methods are `enqueue(UUID)`, `IngestionStatus status()` and `stop()`, which interrupts the workers.
  - It talks to documents through a small port, `ingestion/DocumentLifecycle`, implemented by `DocumentLibrary`. The port provides `claim(id)`, `stillProcessing(id)`, `completeReady(...)`, `markFailed(...)` and `fileName(id)`. This avoids a package cycle.
  - The worker frame, for each ID taken:
    ```text
    try {
      if (!lifecycle.claim(id)) { log ingestion.skipped; return; }      // claim is inside the frame
      wait while this worker's abandoned extraction thread is alive (re-check every 1 s; after one more
        extractionTimeout log ingestion.extraction.stuck once and set status.stuck)
      result = run ingestion on the extraction executor; Future.get(extractionTimeout)
        timeout -> cancel(true); Failed(UNREADABLE_PDF, TIME); if the thread hasn't stopped in 5 s,
                   mark it abandoned, replace the executor, log ingestion.extraction.abandoned
      Ready -> lifecycle.completeReady  (Cancelled if the row is gone)
      Failed -> lifecycle.markFailed(reason)
      Cancelled -> log ingestion.cancelled phase=
    } catch (Throwable t) {
      lifecycle.markFailed(id, INTERRUPTED)  (its own failure -> log ingestion.status_write_failed)
      rethrow if Error
    } finally { uploadStore.delete(id) }
    ```
  - `IngestionStatus(int queued, int active, int abandoned, boolean stuck)` is a C3 addition for u4's health check. It is documented in ADR-0006.
  - Remove `DocumentsConfiguration.ingestionExecutor` and its unbounded `ThreadPoolTaskExecutor`.
  - `IngestionQueueTest`, with a fake lifecycle and a fake ingestion:
    - FIFO order at concurrency 1;
    - the queue's elements are `UUID`s;
    - 5 enqueued behind a blocked run keep their order;
    - a not-claimable ID is skipped and its file is deleted;
    - `RuntimeException` and `OutOfMemoryError` from ingestion both lead to `markFailed(INTERRUPTED)` and a file delete, and the worker thread survives the `RuntimeException`;
    - a run that ignores interruption (it blocks on a latch) gives `UNREADABLE_PDF/TIME`, the abandoned count is 1, the next document waits until the latch is released, then completes, and the abandoned count is back to 0;
    - `markFailed` throwing is logged and doesn't kill the worker.

- [x] **Step 8: Document library: upload, list, delete** (BR11.1–BR11.4, BR12.1–BR12.3, BR13.1, BR15.1–BR15.4; NFR1.8–NFR1.10, NFR5.7, NFR6.11, NFR7.9; performance-design §1–§2; reliability-design §2)
  - `DocumentLibrary.accept(MultipartFile file)`, in this order:
    1. no part or 0 bytes → `MISSING_FILE` or `EMPTY_UPLOAD`;
    2. size > limit → `FILE_TOO_LARGE`;
    3. `PdfSignature` over `getInputStream()` → `UNSUPPORTED_MEDIA_TYPE`;
    4. stream SHA-256;
    5. `repository.findActiveByHash` → `DUPLICATE_DOCUMENT` with that ID;
    6. insert `pending`, where a `DuplicateKeyException` on `documents_active_hash_uq` means a concurrent duplicate won: look up the winner and answer `409`;
    7. `uploadStore.moveIn` (on failure: delete the row, then `UploadStorageException`);
    8. `ingestionQueue.enqueue`;
    9. log `document.accepted documentId= sizeBytes= durationMs=`.

    The file name is taken from the part (`UNNAMED` when blank) and stored as metadata only. Rejections log `document.rejected code= sizeBytes=`.
  - `list()`: one query, `ORDER BY uploaded_at DESC, id`.
  - `delete(UUID)`: in one transaction, `lockStatus` (404 if missing), then `DELETE FROM documents WHERE id=?` (chunks cascade), returning the chunk count from a `SELECT count(*)` inside the transaction. After the commit, `uploadStore.delete(id)`. Log `document.deleted documentId= statusAtDeletion= chunksRemoved=`.
  - `completeReady` keeps the u1 lock-and-check, also writes `chunk_count`, and returns `false` (cancelled) instead of throwing when the row is missing or not `processing`. `stillProcessing(id)` is a primary-key status read.
  - `DocumentRepository` adds `findActiveByHash`, `findAllNewestFirst`, `delete` and `failAllUnfinished`, and `chunk_count` mapping.
  - `DocumentResponse` and `Document` gain `chunkCount` (null until ready). The response field is additive in C1.
  - `DocumentController`:
    - `POST` passes the `MultipartFile` (`required = false`, so a missing part reaches our own `MISSING_FILE`);
    - `GET /api/v1/documents` returns a list;
    - `DELETE /api/v1/documents/{id}` returns `204`.

    Both new endpoints stay under the API key filter.
  - Tests:
    - `DocumentLibraryTest` (mocks): each rejection writes no row and no file; the duplicate pre-check; the `DuplicateKeyException` path; a move failure deletes the row; the order of the checks.
    - `DocumentControllerTest`: 202 with `Location`; each error code with no file name in the body; list empty `[]`; delete 204 and 404; 401 without the key on the new endpoints.

- [x] **Step 9: Startup recovery** (BR14.1, BR14.2; NFR5.6, NFR8.14; reliability-design §4)
  - Add `ingestion/StartupRecovery`, a `SmartLifecycle` with phase `Integer.MIN_VALUE + 100`, so it runs before the web server and `IngestionQueue`:
    1. `uploadStore.ensureDirectories()`;
    2. `lifecycle.failAllUnfinished()`: in one transaction, delete the chunks of `pending` and `processing` documents and set them `failed(INTERRUPTED)`, returning the IDs;
    3. `uploadStore.sweep()`;
    4. log `recovery.interrupted count= documentIds=` (WARN when > 0) and `recovery.temp_swept count= failed=`.

    A database failure in step 2 fails startup.
  - `StartupRecoveryIT`: seed `pending`, `processing` (with chunks), `ready` and `failed` rows plus leftover files including `multipart/` leftovers, then run recovery. The first two are `failed(INTERRUPTED)` with no chunks, the others are unchanged, the directory is empty, and the same bytes can be uploaded again (`202`).

- [x] **Step 10: Lifecycle integration tests** (AC2.3–AC2.9, AC3.1–AC3.3; NFR1.8, NFR2.5, NFR5.7, NFR6.8–NFR6.11, NFR7.6, NFR7.9)
  - `UploadValidationIT` (limit set to 1 MB): 0.9 MB is 202; 1.1 MB is 413 with the limit named; an octet-stream PDF is 202; a renamed DOCX is 415; an empty file is 400; no part is 400. After every rejection there is no new row and no file in `uploadTempDir`, apart from the framework spool, which is gone after the request.
  - `DuplicateUploadIT`:
    - the same file twice gives 202 then 409 with `existingDocumentId`;
    - two parallel identical uploads (two threads, a latch) give exactly one 202 and one 409;
    - after the first fails or is deleted, the re-upload is 202.
  - `IngestionLifecycleIT` (fake gateway with controllable latches):
    - two uploads at concurrency 1: the second stays `pending` until the first ends;
    - delete while `pending`: never processed (0 embed calls) and no file left;
    - delete during embedding: the run stops within one batch (fewer embed calls than the full run), the document is gone and `KnowledgeIndex.search` returns none of its chunks;
    - delete racing the ready transaction (release the gateway and delete together, 20 repetitions): never a `ready` document without chunks;
    - a gateway failing with 503 ×3 gives `failed(EMBEDDING_UNAVAILABLE)`, no chunks, and the next upload becomes `ready`;
    - a page-limit PDF gives `failed(UNREADABLE_PDF)` and the next upload becomes `ready`;
    - `202` arrives while the document is still `pending` or `processing` (NFR1.8 behaviour);
    - after `ready`, `failed` and delete, the temporary file is gone.
  - `LibraryIT`: list newest first with ties broken by ID; empty is `[]`; delete of a ready document with about 2,000 chunks removes them all; delete of an unknown ID is 404.
  - Update `DocumentFlowIT` for the new upload path (still threshold 0.2).

- [x] **Step 11: Log safety** (BR15.5; NFR8.11, NFR8.12, NFR8.15; observability-design §1–§2)
  - Extend `LogSafetyIT` with an upload named `SENTINEL-FILENAME-7f3a.pdf` whose text contains `SENTINEL-TEXT-91c2`, at DEBUG for the root logger, through:
    - accepted, then ready;
    - a duplicate rejection;
    - a page-limit failure;
    - a delete during processing;
    - an `INGESTION` retry;
    - startup recovery.

    Neither sentinel may appear in any captured line or in any error body.
  - Add `IngestionLogEventsTest` (log capture), which asserts each event name and its fields from observability-design §1.

- [x] **Step 12: ADR, configuration docs and smoke script** (infrastructure-specification §5; cicd-pipeline Release script)
  - `docs/adr/0006-pdf-extraction-limits.md` (Context, Decision, Consequences, Alternatives Rejected). It covers:
    - the three limits;
    - the every-page loop and why `toDocument` isn't used;
    - the watchdog and the per-worker abandoned-thread cap;
    - the accepted residual risk;
    - the dropped mixed memory budget;
    - the C3 signature changes (`Ingestion.process`, `ModelGateway.embed`, `IngestionStatus`) and the C5 retry amendment;
    - the cancellation bounds (60 s for a timeout, about 181 s for three slow 5xx replies);
    - the rollback note on duplicates through the previous image;
    - future work: honour `Retry-After` if 429 is ever retried.
  - `.env.example`: the five new `INGESTION_*` settings with their defaults, and a note that `INGESTION_CONCURRENCY=2` needs `mem_limit` raised.
  - `scripts/smoke.ps1` and `scripts/smoke.sh`: after the existing answer check, list the documents and check that the sample is present, then delete it and check `204`. The smoke run leaves nothing behind.

- [x] **Step 13: Full verify.** Run `.\mvnw.cmd spotless:apply`, then `.\mvnw.cmd verify` (format, compile, every unit test and integration test, and 80% JaCoCo). Fix any failure in code, never by weakening a test or the floor. Record the counts and the coverage in `code-summary.md`.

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
