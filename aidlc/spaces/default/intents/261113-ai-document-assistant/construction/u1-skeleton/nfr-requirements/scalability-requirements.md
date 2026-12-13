# Scalability Requirements: u1-skeleton

Sources: `inception/requirements-analysis/requirements.md` (NFR6, FR2.11), `construction/u1-skeleton/functional-design/functional-spec.md` (WF3), and `inception/domain-design/decisions.md` (ADR-002 holds a document's chunks in memory).

| ID | Requirement | Target | Verified by |
|---|---|---|---|
| NFR6.1 | Background ingestion runs on a bounded executor | Concurrency 1 by default (configurable). The queue is unbounded for v1's owner-driven uploads | Unit test of executor configuration |
| NFR6.2 | Vector search uses an approximate nearest-neighbour index on the embedding column | HNSW index (cosine) created by the baseline migration | Migration test; query plan check in an integration test |
| NFR6.3 | Embeddings are requested in batches rather than one call per chunk | Configurable batch size, default 32 chunks per call | Unit test counting gateway calls |

**Load projection:** up to about 50 PDFs × 800 pages, about 150,000 chunks at most (C-22). The skeleton exercises this with one sample PDF. The capacity check at the bound is deferred to Build and Test (NFR6).
