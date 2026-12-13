# Reliability Design: u3-ingestion-lifecycle

Sources: `construction/u3-ingestion-lifecycle/nfr-requirements/reliability-requirements.md` (NFR5.5–NFR5.8, NFR12.11–NFR12.13), `construction/u3-ingestion-lifecycle/functional-design/rules.md` (BR13.6–BR13.8, BR14, BR15.2–BR15.4) and `functional-spec.md` (WF-I, WF-S, WF-L), `nfr-design-questions.md` (Q1 = A), and u1's ADR-008 (timeouts).

## 1. Every run ends (NFR5.5)

The worker's outer frame has this shape:

```text
claim:   UPDATE documents SET status='processing' WHERE id=? AND status='pending'   -- 0 rows -> skipped
try:     result = ingestion.process(UploadStore.open(id), fileName, stillWanted)
         Ready      -> ready transaction (§2)
         Failed(r)  -> markFailed(id, r)
         Cancelled  -> nothing to write (the row is gone or no longer processing)
catch Throwable t:
         markFailed(id, INTERRUPTED)     -- conditional on status='processing'
         rethrow t if it is an Error     -- after the status write, so the row never stays processing
finally: UploadStore.delete(id)          -- idempotent, never throws
```

- `markFailed` is `UPDATE ... SET status='failed', failure_reason=? WHERE id=? AND status='processing'`, so it never resurrects a deleted row or overwrites `ready`.
- A missing or unreadable temporary file is `Failed(INTERRUPTED)` (BR13.8).
- If `markFailed` itself fails (the database is down), the row stays `processing` until the next startup recovery fails it. This is the one accepted gap, logged as `ingestion.status_write_failed`.

## 2. Ready transaction and delete race (NFR5.7)

```text
ready (one transaction):
  SELECT status FROM documents WHERE id=? FOR UPDATE   -- missing or not processing -> rollback, Cancelled
  INSERT chunks ...
  UPDATE documents SET status='ready', page_count=?, chunk_count=?, updated_at=now() WHERE id=?
delete (one transaction):
  DELETE FROM documents WHERE id=?                      -- chunks cascade
```

Both take the row lock. If the delete commits first, the ready transaction finds no row and rolls back its chunks. If the ready transaction commits first, the delete waits and then removes the ready document with its chunks. A ready document without chunks never exists. Test: a fake gateway that blocks on the last batch, a delete issued, the gateway released. The document is gone and `KnowledgeIndex.search` returns no chunk of it.

## 3. Extraction watchdog (Q1 = A)

- Each worker has its own single-thread `pdf-extract-<n>` executor. The worker submits the extraction and waits with `Future.get(remaining deadline)`.
- **Normal limits** are hit inside the per-page hook (performance-design §4) and come back as `ExtractionLimitException`.
- **On timeout** (a parse or one page that never returns): the worker cancels the future (interrupting the thread), ends the document `failed(UNREADABLE_PDF)` with `limit=time`, and waits up to 5 s for the thread to stop. If it doesn't, the worker replaces its extraction executor with a new one, marks the old daemon thread abandoned, and logs `ingestion.extraction.abandoned`. The queue moves on either way.
- The abandoned thread keeps its PDF in memory until PDFBox returns. This is the accepted residual risk in ADR-0006.

## 4. Startup recovery (NFR5.6)

`StartupRecovery` is a `SmartLifecycle` whose phase is lower than the web server's, so it finishes before the server accepts requests and before `IngestionQueue` starts its workers:

1. Create `uploadTempDir` and `uploadTempDir/multipart` if missing.
2. In one transaction: delete the chunks of every `pending` or `processing` document and set them `failed(INTERRUPTED)`.
3. Delete every file under `uploadTempDir`, including the multipart spool.
4. Log `recovery.interrupted` and `recovery.temp_swept`.

A failure in step 2 stops startup (the database is unusable anyway). A file that can't be deleted in step 3 is logged by count and doesn't stop startup.

## 5. Retry profiles (NFR12.11–NFR12.13)

| Profile | Retries | Not retried | Used by |
|---|---|---|---|
| `INGESTION` | Connection errors and HTTP 5xx: twice, at 200 ms then 400 ms | 429, other 4xx, timeouts, malformed replies | Ingestion batches |
| `QUERY` | Connection errors only, same delays | Everything else | Question embeddings (u2, unchanged) |

- The existing gateway retry loop takes the profile's predicate. The read and connect timeouts don't change (60 s and 5 s for ingestion, u1 ADR-008).
- 429 is not retried (Q5 of functional design). If it is ever retried, `Retry-After` must be honoured: noted in ADR-0006's future-work line.
- Tests use a stub HTTP server: 503 then 200 (ready, two calls), 503 three times (`failed(EMBEDDING_UNAVAILABLE)`, three calls), 429 once (failed, one call), and a query embedding with 503 (one call, u2 behaviour).

## 6. Migration safety (NFR5.8)

`V2` creates the partial unique index without `IF NOT EXISTS` tricks or a pre-clean. On a database holding duplicate active rows, Flyway fails and startup stops with the PostgreSQL error, so no data is dropped. The README (u6) states the precondition and the query that finds duplicates. An integration test applies `V1` and `V2` to an empty database.
