# Functional Specification: u3-ingestion-lifecycle

Inputs: `inception/units-generation/unit-of-work.md` (U3), `inception/units-generation/unit-of-work-story-map.md`, `inception/user-stories/stories.md`, `inception/requirements-analysis/requirements.md`, `inception/domain-design/components.md`, `inception/contract-design/contract-summary.md`, the u1 design (`construction/u1-skeleton/functional-design/`), and this stage's `entities.md`, `rules.md` and `functional-design-questions.md` (Q1–Q5).

## Purpose and stories

This Unit makes the document lifecycle robust and adds library management. It implements these stories from `inception/user-stories/stories.md`:

- **Uploads:** US2.3 (wrong or empty file), US2.4 (too large), US2.5 (duplicates).
- **Processing:** US2.6 (no text), US2.7 (unreadable), US2.8 (embedding retries and concurrency), US2.9 (restart recovery).
- **Library:** US3.1 (list), US3.2 (delete), US3.3 (cancel during processing).

It extends u1's upload → background ingestion → ready path (US2.1, US2.2) without re-owning it.

## WF-U: Upload a PDF (`POST /api/v1/documents`)

| Step | Action | Stops with | Rules |
|---|---|---|---|
| U1 | The multipart request is read. A body above the derived framework limit is cut off early | `413 FILE_TOO_LARGE` | BR11.2 |
| U2 | Check that a `file` part exists and has at least 1 byte | `400 MISSING_FILE` / `400 EMPTY_UPLOAD` | BR11.1 |
| U3 | Check size ≤ `maxUploadSize` | `413 FILE_TOO_LARGE`, naming the limit | BR11.2 |
| U4 | Look for `%PDF-` in the first 1,024 bytes (declared type ignored) | `415 UNSUPPORTED_MEDIA_TYPE` | BR11.3 |
| U5 | Compute SHA-256; look for an active document with that hash | `409 DUPLICATE_DOCUMENT` + `existingDocumentId` | BR12.1, BR12.2 |
| U6 | Insert the `pending` Document. A uniqueness violation means a concurrent duplicate won | `409 DUPLICATE_DOCUMENT` + the winner's ID | BR12.3 |
| U7 | Write the bytes to `uploadTempDir/<id>.pdf` | Write fails: remove the row → `500 INTERNAL_ERROR` | BR13.1 |
| U8 | Queue the document ID for the workers; respond `202` with ID and `pending` | — | BR13.3, u1 BR1.1 |

Steps U2–U5 run before anything is written, so every rejection leaves nothing behind (BR11.4).

## WF-I: Process one document (background worker)

The queue holds document IDs only. The temporary file's path is derived from the ID (BR13.1).

1. **Claim the document.** The worker moves it from `pending` to `processing`. If the row is gone because the document was deleted while pending, it stops, deletes the file and logs `ingestion.skipped` (BR15.3).
2. **Read and extract.** The worker reads the temporary file and extracts the text page by page (u1).
   - If the file is missing, a delete got there first when the row is gone too, and that counts as a cancellation. If the row still exists, the run ends `failed(INTERRUPTED)` (BR15.4, BR13.8).
   - A PDF that can't be opened, is corrupt or is encrypted ends `failed(UNREADABLE_PDF)` (BR13.5).
   - A PDF with no text on any page ends `failed(NO_EXTRACTABLE_TEXT)`.
   - Pages without text are skipped (BR13.4).
3. **Chunk.** Pages are split into chunks, never across a page boundary (u1 BR2.2–BR2.4).
4. **Embed in batches.** Before each batch, the worker checks that the document still exists. If it is gone, it stops and logs `ingestion.cancelled` (BR15.4).
   - Each batch retries connection errors and HTTP 5xx twice, after 200 ms and then 400 ms.
   - HTTP 429, other 4xx, timeouts and malformed replies are not retried. When retries run out, the document ends `failed(EMBEDDING_UNAVAILABLE)` (BR13.6).
5. **Mark ready.** In one transaction, lock the row and check that it is still `processing`, store every chunk and set `ready` (u1 BR3.1). If the row is gone, nothing is stored.
6. **Clean up.** On every path out of steps 1–5, delete the temporary file (BR13.2).
7. **Catch-all.** Any other error in steps 1–5 ends the run as `failed(INTERRUPTED)`, written in a separate transaction when the row still exists. That covers an unexpected exception, a database error in the ready transaction (which rolls back as a whole), and an unreadable temporary file. Only the error class is logged. If even that write fails, startup recovery catches the document. A run therefore never leaves a document stuck in `processing` holding its hash (BR13.8).

### How cancellation and retries plug into the components (contract C3 and C5 additions)

These are additions to the existing interfaces. Contract C3 allows the extending Unit to make them, and every caller is updated in the same change.

| Component | Change | Why |
|---|---|---|
| Ingestion | `process(pdf, fileName, cancellation)` takes a cancellation check, a yes/no question it asks before each embedding batch. It now does the batching itself (`embeddingBatchSize` texts per call) and returns `IngestionResult.Cancelled` when the check says no | Gives the worker control between batches (BR15.4, AC3.3.1) |
| ModelGateway | `embed(texts, RetryProfile)` with two profiles. `INGESTION` retries connection errors and HTTP 5xx. `QUERY` retries connection errors only, and the question path (u2 `embedQuery`) uses it. Both use the existing `MODEL_MAX_RETRIES`, `MODEL_INITIAL_BACKOFF` and `MODEL_MAX_BACKOFF`. HTTP 429, other 4xx, timeouts and malformed replies are never retried | One retry mechanism, two policies, and no new setting (BR13.6) |
| DocumentLibrary | Supplies the cancellation check ("does my row still exist?"), maps `Cancelled` to "log and stop", and maps any uncaught error to `failed(INTERRUPTED)` | BR13.8, BR15.4 |

## WF-S: Startup recovery

This runs before the ingestion workers accept any work.

1. Create `uploadTempDir` if it is missing and delete every file in it (BR14.2).
2. For each `pending` or `processing` document, in one transaction, remove its chunks and set `failed(INTERRUPTED)`. Log the count, and each ID (BR14.1).
3. Interrupted documents now free their hash, so the same file can be uploaded again (BR12.2, AC2.9.2).

## WF-L: Library management

- **List** (`GET /api/v1/documents`): every document, newest first (ties broken by ID), as `DocumentResponse` entries. An empty library returns `200 []` (BR15.1).
- **Get** (`GET /api/v1/documents/{id}`): unchanged from u1. An unknown ID returns `404`.
- **Delete** (`DELETE /api/v1/documents/{id}`): in one transaction, remove the chunks and the row, then delete the temporary file if there is one. Responds `204`; an unknown ID returns `404 DOCUMENT_NOT_FOUND` (BR15.2).
  - A `pending` document is never processed (BR15.3).
  - A `processing` document stops at its next batch and never becomes searchable (BR15.4).

## Document lifecycle

```mermaid
stateDiagram-v2
    [*] --> pending: upload accepted (202)
    pending --> processing: worker claims it
    pending --> failed: restart (INTERRUPTED)
    processing --> ready: chunks stored in one transaction
    processing --> failed: UNREADABLE_PDF, NO_EXTRACTABLE_TEXT, EMBEDDING_UNAVAILABLE, or restart (INTERRUPTED)
    pending --> [*]: deleted
    processing --> [*]: deleted (worker stops)
    ready --> [*]: deleted (chunks removed)
    failed --> [*]: deleted
```
<!-- Text fallback: an accepted upload is pending; a worker moves it to processing; processing ends ready (chunks stored in one transaction) or failed with a typed reason; a restart fails pending and processing documents as INTERRUPTED; a document in any state can be deleted, which removes it and its chunks. -->

## Error responses (catalogue C2; rendered centrally)

| Code | Status | When | Extra property |
|---|---|---|---|
| `MISSING_FILE` | 400 | No `file` part | — |
| `EMPTY_UPLOAD` | 400 | 0-byte file | — |
| `FILE_TOO_LARGE` | 413 | Over `maxUploadSize`; detail names the limit (for example "The file is larger than the 50 MB limit.") | — |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | No `%PDF-` in the first 1 KB | — |
| `DUPLICATE_DOCUMENT` | 409 | Same bytes as an active document | `existingDocumentId` |
| `DOCUMENT_NOT_FOUND` | 404 | Get or delete with an unknown ID (u1) | — |

`detail` never contains the file name or any document text.

## Configuration

| Setting | Default | Env |
|---|---|---|
| `maxUploadSize` | 50MB | `INGESTION_MAX_UPLOAD_SIZE` |
| `uploadTempDir` | `${java.io.tmpdir}/docassistant-uploads` | `INGESTION_UPLOAD_TEMP_DIR` |
| `concurrency` | 1 | `INGESTION_CONCURRENCY` (u1) |
| embedding retries | 2 at 200/400 ms. The ingestion profile retries connection errors and 5xx | existing `MODEL_MAX_RETRIES`, `MODEL_INITIAL_BACKOFF`, `MODEL_MAX_BACKOFF` (no new setting) |

## Derived views

### Entity relationships

Derived from `entities.md`.

```mermaid
erDiagram
    Document ||--o{ Chunk : "owns; removed together"
    Document ||--o| PendingUpload : "while pending or processing"
    Document ||--|| LibraryEntry : "is listed as"
```
<!-- Text fallback: a Document owns zero or more Chunks, removed together on delete; while pending or processing it has one temporary PendingUpload file; each Document is listed as one LibraryEntry. -->

### Rules summary

Derived from `rules.md`.

| Group | Rules | Stories |
|---|---|---|
| Upload validation | BR11.1–BR11.4 | US2.3, US2.4 |
| Duplicates | BR12.1–BR12.3 | US2.5, US2.9 |
| Pending storage and processing | BR13.1–BR13.8 | US2.6, US2.7, US2.8 |
| Restart recovery | BR14.1–BR14.2 | US2.9 |
| Library management | BR15.1–BR15.5 | US3.1, US3.2, US3.3 |

## Decisions recorded

- **Declared content type (Q3).** The owner chose to ignore it entirely, so the `%PDF-` signature is the only type check. FR1.2 mentions "content type and the `%PDF-` file signature". The signature is the stronger check, and ignoring the header keeps `curl` and generic clients working.
- **429 during ingestion (Q5).** It is never retried on a fixed delay. A 429 from the embedding server is backpressure, so the batch fails and the document ends `EMBEDDING_UNAVAILABLE`. It can be uploaded again. If 429 is ever retried, it should honour `Retry-After`; that is deferred to an ADR.
