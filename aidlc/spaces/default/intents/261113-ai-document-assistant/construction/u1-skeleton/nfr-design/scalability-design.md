# Scalability Design: u1-skeleton

Implements `construction/u1-skeleton/nfr-requirements/scalability-requirements.md` (NFR6.1–NFR6.3), given the ADR-002 in-memory batch and the single-instance deployment in `inception/units-generation/unit-of-work.md`.

| ID | Design |
|---|---|
| NFR6.1 | A dedicated `ThreadPoolTaskExecutor` named `ingestionExecutor` with core and max size `ingestion.concurrency` (default 1) and an unbounded queue. Uploads return 202 immediately and wait as `pending` in the queue |
| NFR6.2 | The baseline Flyway migration creates `chunks.embedding vector(768)` (dimension from the pinned model) and an HNSW index `USING hnsw (embedding vector_cosine_ops)`. Search orders by cosine distance (`<=>`) with `LIMIT topK` |
| NFR6.3 | Ingestion embeds chunk texts in batches of `ingestion.embedding-batch-size` (default 32) per gateway call |

**Scaling model:** a single instance with vertical headroom. The service keeps no session state, so a later shared host can run it unchanged. No horizontal scaling is designed for v1.

**Capacity thresholds:** at the design bound (about 150,000 chunks), HNSW search stays sub-second on a laptop. The full-scale check is deferred to Build and Test (NFR6), and the 800-page memory measurement to u3.
