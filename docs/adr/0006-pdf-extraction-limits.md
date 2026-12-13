# ADR 0006: Limits on PDF extraction, an ingestion watchdog, and profile-based embedding retries

**Status:** Accepted (owner, u3 NFR design Q1 = A; u3 code generation).

## Context

- u3 accepts PDFs of up to 50 MB and processes them in the background. A hostile or broken PDF can claim
  thousands of pages, expand a small file into an enormous amount of text, or make PDFBox spin on one page.
  One such file must not stall the queue or exhaust the service's memory (NFR7.8; security-design §5).
- Scanned documents have pages without text. A check that runs only when a page yields text would skip them,
  so a 2,000-page scan could neither be cancelled nor timed out (NFR-design review, Major 1).
- The container is limited to 1,536 MB (`mem_limit`), sized for one worker extracting plus one stuck extraction
  (infrastructure-specification §1).
- Ingestion embedding batches meet transient LM Studio errors (HTTP 5xx while a model loads). u2 retried
  connection errors only, for every embedding call (contract C5).

## Decision

### Three extraction limits

| Setting | Default | Checked | On breach |
|---|---|---|---|
| `INGESTION_MAX_PAGES` (`ingestion.max-pages`) | 2,000 | Right after PDFBox opens the file, before any text is extracted | `failed(UNREADABLE_PDF)`, log `limit=pages` |
| `INGESTION_MAX_EXTRACTED_CHARS` (`ingestion.max-extracted-chars`) | 20,000,000 | After every page, on the running total | `failed(UNREADABLE_PDF)`, log `limit=characters` |
| `INGESTION_EXTRACTION_TIMEOUT` (`ingestion.extraction-timeout`) | 5 min | Before every page, against a deadline; and by the watchdog | `failed(UNREADABLE_PDF)`, log `limit=time` |

Every value is validated at startup as positive; a bad value stops startup with an error naming the setting.

### Our own page loop, not `toDocument`

`PdfPageExtractor` opens the temporary file with PDFBox `Loader.loadPDF(File)` (a buffered random-access reader)
and walks the pages itself. Before **every** page, blank ones included, it asks whether the document is still
wanted (a cancellation check) and checks the deadline. Page text still comes from Spring AI's
`PDFLayoutTextStripperByArea` over the page's media box with the same `ExtractedTextFormatter` as Spring AI's
`PagePdfDocumentReader.handleSinglePage`, so u1's text and page numbers are unchanged. Spring AI's reader is not
used: its per-page hook (`toDocument`) is only called for pages that yield text, and it reads the whole file
into memory.

### Watchdog and the abandoned-thread cap

- Each ingestion worker runs a document on its own single-thread daemon executor (`pdf-extract-<n>`).
- The run signals progress every time it asks whether the document is still wanted: once per page and once per
  embedding batch. If no signal arrives for `extraction-timeout` (a parse or a page that never returns), the
  worker interrupts the run and fails the document `UNREADABLE_PDF` with `limit=time`.
- If the thread has not stopped 5 s after the interrupt, the worker abandons it (`ingestion.extraction.abandoned`)
  and replaces the executor. **A worker keeps at most one abandoned thread**: while it is alive, the worker does
  not start the next document, which stays `pending`. After a further `extraction-timeout` the worker logs
  `ingestion.extraction.stuck` once and `IngestionQueue.status().stuck()` is true. The flag clears when the
  thread exits; a restart clears it too.
- `ingestion.concurrency` is limited to 1 or 2. Each extra worker needs about 600 MB more container memory (one
  active extraction plus one abandoned slot); `.env.example` says so.

### Accepted residual risk

A decompression bomb can still raise memory sharply inside one page before a check runs, and an abandoned
thread keeps using CPU and holding its PDF until PDFBox returns. Uploads need the API key and the only caller
is the trusted owner, so this is accepted. An `OutOfMemoryError` still ends the document `failed(INTERRUPTED)`.

### The mixed memory budget is dropped

NFR7.8 and the tech-stack notes mentioned PDFBox's mixed memory budget (heap plus a scratch file). It is not
built: a scratch file would be a second confidential copy of the document on disk, and the buffered file reader
already keeps the parser from loading the whole file. The bound is one PDF per worker, the character cap, and
the container's memory limit.

### Contract changes

- **C3 (internal ingestion contracts), signature changes** with every caller updated in the same change:
  - `Ingestion.process(UUID documentId, Path pdf, String fileName, BooleanSupplier stillWanted, Instant deadline)`
    replaces `process(UUID, byte[], String)`. It batches embeddings itself (`gateway.embedding-batch-size`, no
    new setting) and returns the sealed `IngestionResult` = `Ready(pageCount, chunks)` | `Failed(reason, limit)`
    | `Cancelled(phase)`.
  - `PdfPageExtractor.extract(Path, ExtractionLimits, BooleanSupplier, Instant)` replaces `extract(byte[])`.
  - **Addition:** `IngestionQueue.status()` returns `IngestionStatus(queued, active, abandoned, stuck)` for u4's
    health check, which reports ingestion as degraded while `stuck` is true.
- **C5 (model gateway) amendment:** `ModelGateway.embed(List<String> texts, RetryProfile profile)` replaces
  `embed(List<String>)`. `INGESTION` retries connection errors **and HTTP 5xx**; `QUERY` (question embeddings,
  the startup probe) retries connection errors only, as before. Both use `MODEL_MAX_RETRIES` (2) with 200 ms
  then 400 ms backoff. HTTP 429, other 4xx, timeouts and malformed replies are never retried.

### Cancellation bounds (NFR6.8)

A document deleted while processing stops at its next page or embedding batch:

| Phase at deletion | Worst case until the worker stops |
|---|---|
| Extracting | One page (bounded by the 5 min deadline) |
| Embedding, LM Studio timing out | One batch: the 60 s read timeout. A timeout is **not** retried, so at most about 60 s |
| Embedding, LM Studio answering 5xx slowly | One batch with its retries: 3 slow replies (up to 60 s each) plus 0.6 s backoff, about 181 s |

The delete itself returns `204` at once; the worker's ready transaction finds no row and stores nothing.

## Consequences

- *Positive:* one hostile PDF costs at most its own document and up to 5 minutes of queue time; the next document
  proceeds. Transient LM Studio 5xx errors during ingestion no longer fail documents. Scanned pages are counted
  and cancellable.
- *Negative:* a stuck abandoned thread holds one worker until it exits or the service restarts; the health
  check (u4) makes it visible. The page loop re-implements a few lines of Spring AI's reader, which a Spring AI
  upgrade must keep in step with (`PdfPageExtractorTest` pins the text output).
- *Rollback:* migration `V2` (the partial unique index on active content hashes, the list index and
  `chunk_count`) is forward-only. The previous image starts against a `V2` database: Flyway's default
  `ignoreMigrationPatterns` (`*:future`) accepts the newer applied migration (checked by `MigrationIT`). On the
  previous image a duplicate upload answers `500` instead of `409`, because its code does not map the unique
  violation. That is accepted for a rollback window; restoring the pre-deploy `pg_dump` removes `V2` entirely.
- *Security:* the uploaded file name never reaches a path (`UploadStore.pathFor(UUID)`); limit failures log a
  constant (`pages`, `characters`, `time`), never content.
- *Future work:* if HTTP 429 is ever retried, honour `Retry-After` instead of the fixed backoff.

## Alternatives rejected

- **Spring AI's reader with an overridden `toDocument` hook** (the NFR design's first plan): skips pages without
  text, so blank or scanned pages escape the cancellation and time checks.
- **PDFBox mixed memory with a scratch file:** a second confidential copy on disk, for little gain once the file
  is read through a buffered reader.
- **No watchdog, deadline checks only:** a single page or a parse that never returns would hold the worker
  forever.
- **Unlimited abandoned threads:** each one holds a PDF; two or three would exceed the container's memory.
- **Retrying 429 on the fixed backoff:** a 429 is backpressure; retrying it at 200/400 ms adds load when the
  server asked for less.
