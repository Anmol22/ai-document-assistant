**Reviewer:** aidlc-architecture-reviewer-agent

### Review

**Verdict:** READY
**Reviewer:** aidlc-architecture-reviewer-agent
**Date:** 2026-11-17
**Iteration:** 1
**Verdict Dictated:** no

### Findings

| ID | Severity | Location | Finding | Required action | Status |
|---|---|---|---|---|---|
| R-01 | Major | src/test/java/dev/docassistant/ingestion/IngestionQueueTest.java (watchdog tests); src/main/java/dev/docassistant/ingestion/IngestionQueue.java > runIngestion `stillWanted` / `await` | The progress-based watchdog is the recorded deviation from the plan (ADR-0006), but no test exercises the progress signal. IngestionQueueTest mocks `Ingestion`, so `stillWanted` is never called. The only watchdog test is a run that never signals and ignores interrupts. If `lastProgress.set` were removed, every test would still pass, and a healthy 50 MB document with many embedding batches would fail `UNREADABLE_PDF limit=time` after 5 minutes. | Add two tests with a controlled short timeout. (1) A run that calls `stillWanted` regularly for longer than `extractionTimeout` must finish `ready`. (2) A run that stops calling it but does respond to interrupt must fail `UNREADABLE_PDF`, with `abandoned` staying 0. | New |
| R-02 | Minor | src/main/java/dev/docassistant/ingestion/IngestionQueue.java > `timedOut`; application.yml `ingestion.extraction-timeout`, `gateway.embedding-timeout` | The watchdog does not distinguish a hung embedding call from a hung parse: both fail as `UNREADABLE_PDF limit=time`. Nothing validates that one embedding batch with retries (3 x `MODEL_EMBEDDING_TIMEOUT` plus backoff, about 181 s by default) fits inside `INGESTION_EXTRACTION_TIMEOUT`. An owner who raises `MODEL_EMBEDDING_TIMEOUT` above the extraction timeout makes healthy documents fail. | Validate at startup that `(maxRetries+1) x embeddingTimeout + backoff` is below `extractionTimeout`, or document the constraint in `.env.example`. Optionally report an embedding stall as `EMBEDDING_UNAVAILABLE`. | New |
| R-03 | Minor | src/main/java/dev/docassistant/documents/DocumentLibrary.java > `insertPending` (retry branch), `accept` | The retry after a `DuplicateKeyException` where the winner has gone calls `repository.insert` again with no guard. If a third upload wins in between, a raw `DuplicateKeyException` escapes instead of `409`. In `accept`, a failing `repository.delete` in the `moveIn` catch would mask the original storage error and leave a `pending` row with no file and no queue entry until the next restart. | Loop or catch the second insert, mapping it to `duplicate(...)`. Wrap the compensating delete so the original `UploadStorageException` is still thrown. | New |
| R-04 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u3-ingestion-lifecycle/code-generation/traceability.json > BR11.4, NFR6.8, BR15.4 | Some `OK` targets do not carry the ID. BR11.4 (a rejection leaves nothing behind) points to `UploadStore`, but it is implemented in `DocumentLibrary.accept` (write only after every check). NFR6.8 and BR15.4 (cancellation bound) point to `Ingestion.java`, while the per-page check lives in `PdfPageExtractor` and the status read in `DocumentLibrary.stillProcessing`. All three are main-source targets with no test. | Retarget BR11.4 to `DocumentLibrary.java`. Add `PdfPageExtractor.java` and the cancellation tests (`IngestionLifecycleIT`, `IngestionQueueTest`) as targets for NFR6.8 and BR15.4. | New |
| R-05 | Minor | src/main/java/dev/docassistant/ingestion/IngestionQueue.java > `start` / `stop` | `workers` is never cleared on `stop()`, so a stop/start cycle would double-count workers in `status()`. Not reachable in production, where the lifecycle starts once. | Clear `workers` in `stop()`, or note the single-start assumption in the Javadoc. | New |

### Validation Tool Results

| Tool | Result | Interpretation |
|---|---|---|
| `.\mvnw.cmd -q test "-Dtest=IngestionQueueTest"` | PASS (exit 0) | The queue tests are latch- and poll-based, with no fixed sleeps. They cover ordering, the worker frame, OOM replacement, abandonment and the stuck flag, but not the progress signal (see Major). |
| Full `verify` (developer report: 354 unit, 66 integration, 93.83% lines) | Not re-run | Taken as reported. I re-ran only the queue test class. |

### Summary

The concurrency design holds up on review. The ready/delete race is closed by `FOR UPDATE` on both paths. Cancellation, temp-file deletion in `finally` and Error replacement are correct. The abandoned-thread wait before the claim is sound. The extraction limits run on every page. File names never reach a path or a log, and every new endpoint sits under the API key. The retry profiles match the ADR, with 429 never retried. The one real gap is that the documented watchdog deviation (progress-based) has no test, plus a few Minor hardening and traceability items, so the unit is READY.
