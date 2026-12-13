# NFR Design Questions: u2-grounded-answering

Inputs: `construction/u2-grounded-answering/nfr-requirements/` (all six files), `construction/u2-grounded-answering/functional-design/functional-spec.md`, `inception/contract-design/contract-summary.md`, and the u1 gateway decisions (2 retries at 200/400 ms on connection errors only; chat 30 s, question embedding 10 s, connect 5 s).

Two design gaps need your call. Everything else follows from the approved requirements.

## Q1. [Architect] What happens when several questions arrive while LM Studio is still answering one?

Why it matters: LM Studio generates one answer at a time on the laptop GPU. If three people ask at once, the third waits behind two answers of about 10 s each, and with a 30 s chat timeout it can fail with `503` even though nothing is broken (NFR1, NFR12.7).

A. The service lets one chat call run at a time and queues the rest fairly. A question waits at most 20 s (configurable) for its turn; after that it gets `503 LLM_UNAVAILABLE` with a "busy, try again" detail, and the chat timeout starts only once its call begins. The log records the wait time (recommended)
B. No limit in the service: send every question to LM Studio at once and let its own queue and the 30 s timeout decide
C. Like A, but reject with a new `429 LLM_BUSY` code instead of `503`
X. Other (please specify)

[Answer]: C. Queue one chat call at a time, others wait in order up to 20 s (configurable), 30 s generation timeout starts only when the call begins, wait time logged. Reject with 429 LLM_BUSY, not 503. Reasoning: a full queue is backpressure, not unavailability: 429 tells clients to back off and retry, while 503 stays reserved for a genuinely down or failed model. Keeps the failure taxonomy legible (busy is not down). (If U2 scope needs trimming, A/503 is acceptable as a stopgap, but 429 is the correct code.)
**Mode:** chat

## Q2. [Architect] How do we guarantee a narrow `documentIds` filter still returns top K chunks at the full library size?

Why it matters: the HNSW index search with iterative scans stops after a scan limit (pgvector `hnsw.max_scan_tuples`, default 20,000). At the capacity bound of about 60,000–120,000 chunks, a question limited to one small document could return fewer than K chunks (FR4.3, AC1.4.2).

A. Keep the index search with iterative scans, raise the scan limit to 200,000 (above the capacity bound) and `hnsw.ef_search` to 100, set only for the search, both configurable. Add an integration test that seeds about 20,000 chunks and checks that a one-document filter still returns K (recommended)
B. Use an exact (non-index) search whenever `documentIds` is given, and the index only for whole-library questions. Always complete, slower at the bound (about 0.3–1 s)
X. Other (please specify)

[Answer]: A. Keep the HNSW index, raise the scan limit to 200,000 and set ef_search 100 for this query only, both configurable. Add the test that loads ~20,000 chunks and asserts a one-document filter still returns 5. Reasoning: preserves the fast path against the 15 s p95; exact search (B) drops the index on every filtered query for a 0.3-1 s hit at full size on the scoped queries users run most. Record B (exact search for filters) in the ADR as the fallback if filtered correctness proves flaky under tuning.
**Mode:** chat
