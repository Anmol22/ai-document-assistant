# Performance Design: u2-grounded-answering

Sources: `construction/u2-grounded-answering/nfr-requirements/performance-requirements.md`, `scalability-requirements.md` and `tech-stack-decisions.md`, `construction/u2-grounded-answering/functional-design/functional-spec.md` (WF-A), `inception/contract-design/contract-summary.md` (C3, C5), and `nfr-design-questions.md` (Q1, Q2).

## 1. Model calls per question (NFR1.4, NFR1.7)

WF-A is ordered so that the cheap, model-free checks run first. Validation, then the unknown-ID check, then scope resolution decide three outcomes without touching LM Studio. After that, a question makes:

| Outcome | Embedding calls | Chat calls |
|---|---|---|
| `400` validation or unknown IDs | 0 | 0 |
| No searchable documents | 0 | 0 |
| Below threshold | 1 | 0 |
| Answered, declined, no valid label | 1 | 1 |

A counting fake gateway asserts these numbers per outcome. Steps A1–A5 are timed together (`scopeMs`) and must stay under 50 ms at p95 in the timing log.

## 2. Filtered vector search (NFR1.6, NFR6.4) — ADR-011

The search runs in one read-only transaction that sets three pgvector session values with `SET LOCAL`, so they apply to this query only and never leak to pooled connections:

| Setting | Value | Configurable as |
|---|---|---|
| `hnsw.iterative_scan` | `relaxed_order` | fixed |
| `hnsw.max_scan_tuples` | 200,000 (above the NFR6 bound of about 120,000 chunks) | `answering.search.max-scan-tuples` |
| `hnsw.ef_search` | 100 | `answering.search.ef-search` |

The query filters on the scope's ready document IDs. It selects about `topK` candidates by distance through the HNSW index, then re-orders the returned rows by exact distance in an outer query. `relaxed_order` may return rows slightly out of order, and the re-sort fixes that.

```text
SET LOCAL hnsw.iterative_scan = relaxed_order; SET LOCAL hnsw.max_scan_tuples = :maxScan; SET LOCAL hnsw.ef_search = :ef
SELECT * FROM ( SELECT ..., embedding <=> :q AS distance FROM chunks
                WHERE document_id = ANY(:readyIds) ORDER BY embedding <=> :q LIMIT :topK ) c
ORDER BY distance
```

**Test (Q2):** an integration test seeds about 20,000 chunks across many documents, with one small target document of at least 5 chunks. It asserts that a one-document filter returns exactly 5 rows, all from that document, in non-increasing score order. A second assertion checks with `EXPLAIN` that the plan uses the HNSW index, not a sequential scan.

### ADR-011: Filtered search keeps the HNSW index with a raised scan limit

- **Status:** Accepted (owner, NFR design Q2).
- **Context:**
  - FR4.3 and AC1.4.2 require a narrow `documentIds` filter to return up to K chunks.
  - pgvector's iterative scan stops at `hnsw.max_scan_tuples`, which defaults to 20,000. That is below the NFR6 bound of about 60,000–120,000 chunks.
- **Decision:**
  - Keep HNSW for all searches.
  - Use `relaxed_order` iterative scans, with `max_scan_tuples` set to 200,000 and `ef_search` to 100, per query and configurable.
  - Re-sort the results by exact distance.
- **Consequences:**
  - Scoped questions keep the index fast path, protecting the 15 s p95.
  - A filtered search over a very small share of a very large library may scan up to 200,000 index tuples, which is still milliseconds to tens of milliseconds.
  - The scan limit must grow if the library ever exceeds about 200,000 chunks. The README notes this.
- **Alternatives considered:**
  - **Exact (non-index) search for filtered questions.** Always complete, but about 0.3–1 s slower at the bound on the questions users scope most often. **Kept as the fallback** if filtered correctness proves flaky under tuning: switching is a change to one query.
  - **`strict_order` iterative scans.** Returns fewer rows than `relaxed_order` for narrow filters, so it is rejected.

## 3. Prompt size (NFR1.5)

The prompt holds at most `topK` sources (default 5, maximum 20, validated at startup), each at most about `chunkSize` plus a boundary allowance (u1). With 5 sources, the prompt is about 6,000 characters including instructions, well inside the chat model's context.

## 4. Question-embedding timeout (NFR12.6)

The gateway gains `embedQuery(String text)`. It uses its own HTTP client with a 5 s connect timeout and a 10 s read timeout (`MODEL_QUERY_EMBEDDING_TIMEOUT`, default `10s`), separate from the 60 s client used for ingestion batches. Chat keeps 5 s connect and 30 s read. All four values are external configuration, and `.env.example` lists them in u6.

## 5. Chat queue (Q1) — see `reliability-design.md` §2

A question can wait up to 20 s for its turn before its chat call starts. That wait is measured separately (`chatWaitMs`) and is not part of the 30 s chat timeout. Under single-user load the wait is zero, so NFR1 (single-question p95 ≤ 15 s) is unaffected. The u5 evaluation runs questions one at a time.

## 6. Latency budget summary

| Step | p95 budget | How it is held |
|---|---|---|
| Validation and scope | 50 ms | Primary-key and EXISTS lookups only |
| Question embedding | 1 s | One short text; 10 s timeout cap |
| Filtered search | 300 ms | HNSW with iterative scans (§2) |
| Chat wait | 0 s single-user | One chat at a time (reliability §2) |
| Chat | 13 s | At most topK sources; 30 s timeout cap |
| Interpretation | 50 ms | Two precompiled regular expressions |
