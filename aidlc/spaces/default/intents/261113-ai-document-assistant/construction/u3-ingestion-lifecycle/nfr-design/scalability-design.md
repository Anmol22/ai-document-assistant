# Scalability Design: u3-ingestion-lifecycle

Sources: `construction/u3-ingestion-lifecycle/nfr-requirements/scalability-requirements.md` (NFR6.9–NFR6.11) and `performance-requirements.md` (NFR6.7), `construction/u3-ingestion-lifecycle/functional-design/functional-spec.md` (WF-I, WF-L) and `rules.md` (BR13.3), and `inception/contract-design/contract-summary.md` (C4).

## 1. Queue and workers (NFR6.7, NFR6.9)

- A new `IngestionQueue` owns a `LinkedBlockingQueue<UUID>` and `concurrency` platform threads named `ingest-<n>` (default 1, validated `1..4` at startup). It replaces u1's `ThreadPoolTaskExecutor`, whose queue held lambdas that captured the bytes.
- Holding `UUID`s makes NFR6.7 directly testable: the test enqueues five uploads behind a blocked fake and asserts the queue's size and element type.
- Order is first-in, first-out. Each worker takes an ID, reads the row, and skips it (`ingestion.skipped`) unless it is still `pending`. That covers a document deleted while it waited.
- The queue is unbounded by design (NFR6.9). Disk is the real limit (§2).
- Shutdown: workers are interrupted and the documents they hold stay `processing`. Startup recovery fails them `INTERRUPTED` (reliability-design §4).

## 2. Disk use (NFR6.10)

Each queued document holds one file of at most `maxUploadSize`, deleted on every ending. Peak disk use is (queued documents + in-flight requests) × `maxUploadSize`. At the expected bulk-load size of a few documents, that is a few hundred MB at most. A full disk during `transferTo` is handled as in reliability-requirements ("Disk full": `500`, row removed).

## 3. Delete cost (NFR6.11)

`DELETE FROM documents WHERE id = ?` removes the chunks through the existing `ON DELETE CASCADE`, which uses the `UNIQUE (document_id, page_number, chunk_index)` index from `V1` (its leading column is `document_id`). An integration test deletes a document with about 2,000 chunks and checks that no chunk row remains. The HNSW index updates on delete are PostgreSQL's own work and stay small at this size.

## 4. Not in scope

No horizontal scaling and no shared queue. The queue is in process and a restart fails what was queued (FR2.10). `concurrency` above 1 is supported but not recommended on a single GPU.
