# Reliability Requirements: u3-ingestion-lifecycle

Sources: `inception/requirements-analysis/requirements.md` (NFR5, NFR12, FR2.5, FR2.9, FR2.10), `construction/u3-ingestion-lifecycle/functional-design/rules.md` (BR13.6–BR13.8, BR14, BR15.2–BR15.4) and `functional-spec.md` (WF-I, WF-S), and `inception/contract-design/contract-summary.md` (C3, C5).

## Requirements

| ID | Requirement | Verified by |
|---|---|---|
| NFR12.11 | Ingestion embedding batches retry connection errors and HTTP 5xx twice, at 200 ms and then 400 ms, through the gateway's `INGESTION` retry profile. HTTP 429, other 4xx, timeouts and malformed replies are not retried. After the retries the document ends `failed(EMBEDDING_UNAVAILABLE)` (BR13.6, AC2.8.1, AC2.8.2) | Gateway tests against a stub returning 503 then 200 (ready), 503 three times (failed), and 429 once (failed with no retry) |
| NFR12.12 | Question embeddings keep the `QUERY` profile (connection errors only). u2's behaviour is unchanged | Existing u2 gateway tests stay green |
| NFR12.13 | Each embedding batch keeps the 60 s ingestion read timeout and the 5 s connect timeout (u1 ADR-008) | Existing gateway timeout tests |
| NFR5.5 | Every processing run ends in `ready` or `failed`. Unexpected errors, a failed ready transaction and an unreadable temporary file end `failed(INTERRUPTED)`, so no document stays `processing` and holds its hash (BR13.8) | Unit tests injecting each failure; the document's status afterwards |
| NFR5.6 | At startup, before workers accept work, every `pending` or `processing` document becomes `failed(INTERRUPTED)` with its chunks removed, and the temporary directory is emptied (BR14.1, BR14.2, AC2.9.1) | Integration test seeding pending and processing rows plus leftover files, then running the startup recovery |
| NFR5.7 | Deleting a document removes its row and chunks in one transaction. A delete that races with the worker's ready transaction leaves either a deleted document (no chunks) or a ready document that the delete then removes, never a ready document with no chunks (BR15.2, BR15.4) | Integration test: delete during processing with a slow fake. The document is gone and no chunk of it is searchable (AC3.3.1) |
| NFR5.8 | The duplicate rule is enforced by a forward-only database migration (u1 NFR5.3). Applying it to a database with existing duplicate active rows fails loudly rather than dropping data | Migration integration test on an empty database. The README notes the precondition |

## Graceful degradation

| Failure | Behaviour |
|---|---|
| LM Studio down during ingestion | The document fails `EMBEDDING_UNAVAILABLE` after the retries, and the next upload in the queue continues |
| Disk full when saving an upload | `500 INTERNAL_ERROR`, and the row is removed so nothing is left behind (BR13.1) |
| Service restart | Pending and processing documents fail `INTERRUPTED` and can be uploaded again (FR2.10) |
