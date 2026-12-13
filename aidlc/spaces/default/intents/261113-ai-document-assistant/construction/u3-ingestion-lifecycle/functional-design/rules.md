# Business Rules: u3-ingestion-lifecycle

Inputs: `inception/units-generation/unit-of-work.md` (U3), `inception/units-generation/unit-of-work-story-map.md`, `inception/user-stories/stories.md` (US2.3–US2.9, US3.1–US3.3), `inception/requirements-analysis/requirements.md` (FR1.2–FR1.6, FR2.5, FR2.7–FR2.11, FR3.1–FR3.4), `inception/domain-design/components.md`, `inception/contract-design/contract-summary.md` (C1, C2, C4), the u1 rules this Unit builds on (BR1.1–BR3.2), and this stage's `functional-design-questions.md` (Q1–Q5).

Rule groups continue after u2's BR10, so every ID is unique across the service.

```yaml
rules:
  # --- Upload validation (BR11) ---
  - id: BR11.1
    statement: An upload must carry a file part, and the file must not be empty.
    category: validation
    applies_to: upload
    trigger: upload request
    logic: "IF no multipart part named file THEN reject MISSING_FILE (400); IF the file has 0 bytes THEN reject EMPTY_UPLOAD (400)"
    violation: 400; nothing is stored
    source: FR1.4
  - id: BR11.2
    statement: An upload larger than the configured maximum is rejected with a message naming the limit.
    category: validation
    applies_to: upload
    trigger: upload request
    logic: "IF size > maxUploadSize (default 50 MB) THEN reject FILE_TOO_LARGE (413) naming the limit; the framework's multipart limits are set from maxUploadSize so an upload at or under the limit is never rejected by the framework first"
    violation: 413; nothing is stored
    source: FR1.3
  - id: BR11.3
    statement: An upload is a PDF only if the bytes %PDF- appear within its first 1,024 bytes; the declared content type is ignored.
    category: validation
    applies_to: upload
    trigger: upload request, after BR11.1 and BR11.2
    logic: "IF %PDF- is not found in the first 1,024 bytes THEN reject UNSUPPORTED_MEDIA_TYPE (415); the Content-Type header and file extension play no part"
    violation: 415; nothing is stored
    source: FR1.2, functional-design Q3
  - id: BR11.4
    statement: A rejected upload leaves nothing behind.
    category: constraint
    applies_to: upload
    trigger: any BR11 or BR12 rejection
    logic: "No Document row, no PendingUpload file and no log line containing the file name or content"
    violation: n/a
    source: FR1.2, FR1.3, FR1.4

  # --- Duplicates (BR12) ---
  - id: BR12.1
    statement: An upload whose content hash matches an active document is a duplicate.
    category: validation
    applies_to: upload
    trigger: after BR11
    logic: "hash = SHA-256 of the bytes; IF a Document with this hash has status pending, processing or ready THEN reject DUPLICATE_DOCUMENT (409) with existingDocumentId"
    violation: 409; nothing is stored
    source: FR1.5
  - id: BR12.2
    statement: A failed or deleted document does not block a re-upload of the same bytes.
    category: policy
    applies_to: upload
    trigger: duplicate check
    logic: "Only active statuses count; a failed row stays listed but frees its hash; a deleted row no longer exists"
    violation: n/a
    source: FR1.5, FR2.10
  - id: BR12.3
    statement: Duplicate detection holds under concurrent uploads.
    category: constraint
    applies_to: Document.contentHash
    trigger: insert of a pending Document
    logic: "The database enforces active-hash uniqueness; IF the insert violates it THEN the upload is rejected DUPLICATE_DOCUMENT (409) with the winner's id"
    violation: 409
    source: FR1.5, functional-design Q2

  # --- Pending storage and processing (BR13) ---
  - id: BR13.1
    statement: An accepted upload's bytes are written to a server-named temporary file before 202 is returned; only its path waits in the queue.
    category: policy
    applies_to: PendingUpload
    trigger: upload accepted
    logic: "Write the bytes to uploadTempDir/<documentId>.pdf; IF writing fails THEN remove the row and reject INTERNAL_ERROR (500); queue only the document id (the file path is derived from it), never the bytes"
    violation: 500; nothing is left behind
    source: FR1.1, FR1.6, functional-design Q1
  - id: BR13.2
    statement: The temporary file is removed whenever its document stops being pending or processing.
    category: constraint
    applies_to: PendingUpload
    trigger: ready, failed, deleted
    logic: "Delete the file after the final transaction (ready or failed) or the delete; a missing file is not an error"
    violation: a leftover file is swept at the next startup (BR14.2)
    source: functional-design Q1
  - id: BR13.3
    statement: At most concurrency documents are processed at once; the rest stay pending in arrival order.
    category: policy
    applies_to: ingestion
    trigger: upload accepted
    logic: "A fixed pool of concurrency workers with an unbounded first-in-first-out queue of document ids"
    violation: n/a
    source: FR2.11
  - id: BR13.4
    statement: Pages with no text are skipped; a PDF with no text on any page fails with NO_EXTRACTABLE_TEXT.
    category: policy
    applies_to: ingestion
    trigger: extraction
    logic: "IF every page is empty after trimming THEN failed(NO_EXTRACTABLE_TEXT) ELSE chunk only the pages with text, keeping their physical page numbers"
    violation: n/a
    source: FR2.7 (extends u1 BR2.1, BR2.4)
  - id: BR13.5
    statement: A password-protected, corrupt or truncated PDF fails with UNREADABLE_PDF and leaves no chunks.
    category: policy
    applies_to: ingestion
    trigger: extraction
    logic: "IF the PDF cannot be opened or parsed (including an encrypted PDF needing a password) THEN failed(UNREADABLE_PDF)"
    violation: n/a
    source: FR2.8
  - id: BR13.6
    statement: Ingestion embedding calls retry connection errors and HTTP 5xx twice (200 ms, then 400 ms); HTTP 429, other 4xx, timeouts and malformed replies are never retried.
    category: policy
    applies_to: ingestion embeddings
    trigger: an embedding batch fails
    logic: "Ingestion asks the model gateway for its ingestion retry profile (connection errors and 5xx retryable); questions use the query profile (connection errors only). Both profiles share the existing retry count and backoff settings (MODEL_MAX_RETRIES=2, 200 ms then 400 ms). IF a retryable failure AND retries left THEN wait and retry; ELSE the document fails with EMBEDDING_UNAVAILABLE. A malformed embedding reply is not retried and also gives EMBEDDING_UNAVAILABLE"
    violation: failed(EMBEDDING_UNAVAILABLE) with no stored chunks
    source: FR2.9, functional-design Q5
  - id: BR13.8
    statement: Every processing run ends in ready or failed; an unexpected error ends in failed with INTERRUPTED.
    category: constraint
    applies_to: ingestion
    trigger: any error the rules above do not name (an unexpected runtime error, a database error in the ready transaction, an unreadable temporary file while the row still exists)
    logic: "The worker catches every error around steps 1-5; the ready transaction rolls back as a whole; then, in a separate transaction, IF the row still exists and is processing THEN set failed(INTERRUPTED) and log the error class only. IF even that write fails, startup recovery (BR14.1) fails it at the next restart"
    violation: n/a
    source: FR2.1, FR2.5, FR2.10 (INTERRUPTED is the closed-set reason for a run that did not complete)
  - id: BR13.7
    statement: Every ingestion failure leaves no searchable chunks.
    category: constraint
    applies_to: Chunk
    trigger: any failure
    logic: "Chunks are only written in the ready transaction (u1 BR3.1); a failure writes none"
    violation: n/a
    source: FR2.5

  # --- Restart recovery (BR14) ---
  - id: BR14.1
    statement: At startup, every pending or processing document becomes failed with INTERRUPTED and its chunks are removed.
    category: policy
    applies_to: Document
    trigger: application startup, before the ingestion workers accept work
    logic: "FOR each Document with status pending or processing THEN in one transaction remove its chunks and set failed(INTERRUPTED); log the count and ids"
    violation: n/a
    source: FR2.10
  - id: BR14.2
    statement: At startup, the upload temporary directory is emptied.
    category: policy
    applies_to: PendingUpload
    trigger: application startup
    logic: "Delete every file in uploadTempDir; create the directory if missing"
    violation: startup fails only if the directory cannot be created or written
    source: functional-design Q1

  # --- Library management (BR15) ---
  - id: BR15.1
    statement: The list returns every document, newest first, with id, file name, status, page count, failure reason and upload time.
    category: calculation
    applies_to: LibraryEntry
    trigger: list request
    logic: "ORDER BY uploadedAt DESC, id; an empty library returns 200 with an empty list"
    violation: n/a
    source: FR3.1
  - id: BR15.2
    statement: Deleting a document removes it and all of its chunks in one transaction.
    category: policy
    applies_to: Document, Chunk
    trigger: delete request
    logic: "IF the id is unknown THEN DOCUMENT_NOT_FOUND (404); ELSE in one transaction remove its chunks and its row, then remove its PendingUpload file; respond 204"
    violation: 404 for an unknown id
    source: FR3.3
  - id: BR15.3
    statement: A deleted pending document is never processed.
    category: policy
    applies_to: ingestion
    trigger: the worker picks up a deleted document
    logic: "The worker's pending->processing transition finds no row and stops without reading the file"
    violation: n/a
    source: FR3.4
  - id: BR15.4
    statement: A document deleted while processing stops at the next embedding batch and never becomes searchable.
    category: policy
    applies_to: ingestion
    trigger: delete during processing
    logic: "Ingestion splits the chunks into embedding batches itself (embeddingBatchSize texts each) and calls the gateway once per batch; before each batch it asks the cancellation check supplied by DocumentLibrary (does the row still exist?); IF not THEN it returns a Cancelled result and the worker logs ingestion.cancelled by id. A missing row or a missing temporary file when the worker starts reading is also a cancellation when the row is gone. The final ready transaction also finds no row and stores nothing (u1 BR3.1)"
    violation: n/a
    source: FR3.4, functional-design Q4
  - id: BR15.5
    statement: Library operations log ids, counts and sizes only, never file names or content.
    category: constraint
    applies_to: logs
    trigger: every upload, rejection, delete and ingestion event
    logic: "Log documentId, sizeBytes, status, reason, counts and durations; never the file name, bytes or text"
    violation: n/a (log-safety tests)
    source: FR6.3, project rule
```

## Rules Summary

| ID | Rule |
|---|---|
| BR11.1 | A file part must be present and non-empty (`400`) |
| BR11.2 | Size above the configured limit gives `413` naming it; framework limits follow it |
| BR11.3 | `%PDF-` in the first 1 KB decides; declared type ignored (`415`) |
| BR11.4 | Rejections leave nothing behind |
| BR12.1 | Same hash as an active document gives `409` with its ID |
| BR12.2 | Failed or deleted documents free the hash |
| BR12.3 | The database enforces it under concurrency |
| BR13.1 | Bytes wait in a server-named temp file; only the path is queued |
| BR13.2 | The temp file is removed on every ending |
| BR13.3 | Concurrency limit; the rest wait in order as `pending` |
| BR13.4 | Text-less pages skipped; no text at all gives `NO_EXTRACTABLE_TEXT` |
| BR13.5 | Protected or corrupt gives `UNREADABLE_PDF` |
| BR13.6 | Ingestion retries connection errors and 5xx (2×, 200/400 ms), never 429 |
| BR13.7 | A failure leaves no searchable chunks |
| BR13.8 | Every run ends `ready` or `failed`; unexpected errors give `INTERRUPTED` |
| BR14.1 | At startup, pending and processing become `INTERRUPTED`; chunks removed |
| BR14.2 | At startup, the temp directory is emptied |
| BR15.1 | List newest first; an empty list is `200` |
| BR15.2 | Delete removes the row and chunks in one transaction (`204` / `404`) |
| BR15.3 | A deleted pending document is never processed |
| BR15.4 | A delete during processing stops the worker at the next batch |
| BR15.5 | Logs carry IDs, counts and sizes only |
