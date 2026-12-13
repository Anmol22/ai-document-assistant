# Scalability Design: u2-grounded-answering

Sources: `construction/u2-grounded-answering/nfr-requirements/scalability-requirements.md` and `performance-requirements.md`, `construction/u2-grounded-answering/functional-design/functional-spec.md` (WF-A step A5), `inception/contract-design/contract-summary.md` (C3, C4), and `nfr-design-questions.md` (Q1, Q2).

## 1. Scaling model

- **Vertical, single instance.** v1 runs one service container on the laptop, and the GPU is the shared constraint.
- **The service holds no per-question state** (NFR6.6). Each question runs on its servlet request thread, and nothing survives the response. A second instance would need no code change apart from the in-process chat bulkhead, which would then limit each instance separately. That is documented for the shared-host move (u6).

## 2. Scope resolution at the capacity bound (NFR6.5)

DocumentLibrary gains two read operations, an addition to contract C3 that the extending Unit is allowed to make:

| Operation | Query shape | Cost at NFR6 bound (about 50 documents) |
|---|---|---|
| `Set<UUID> readyIds(Set<UUID> ids)` | primary-key lookup `id = ANY(:ids) AND status = 'ready'` | at most 100 index probes |
| `Set<UUID> allReadyIds()` | `status = 'ready'` on the documents table | about 50 rows |

- The whole-library case passes all ready IDs as the filter, so whole-library and scoped questions take the same search path.
- At about 50 documents, the ID list is tiny.
- No query touches chunk rows to decide scope.

## 3. Vector search at the bound (NFR6.4)

- **Index.** HNSW over all chunks (u1 migration), with iterative scans and a 200,000-tuple scan limit (performance-design §2, ADR-011).
- **Capacity limit.** If the library ever grows past about 200,000 chunks, the scan limit must rise or the ADR-011 fallback (exact search for filtered questions) applies. Raising the limit is a configuration change.
- **Plan check.** An integration test checks that the plan uses the index (`EXPLAIN`).

## 4. Concurrency (Q1)

- **Chat.** One chat call at a time across the instance, through a fair queue with a 20 s wait, then `429 LLM_BUSY` (reliability-design §2).
- **Database connections.** Unchanged from u1 (HikariCP defaults). A question holds a connection only during its scope lookups and its search, never while waiting for the model.

## 5. Capacity thresholds

| Resource | Threshold | Action |
|---|---|---|
| Chunks | about 200,000 | Raise `max-scan-tuples`, or switch filtered searches to exact (ADR-011) |
| Concurrent questions | More than 2–3 queued routinely | Expected `429`s. Moving to a shared host with a larger GPU is the remedy, not a code change |
| `documentIds` per request | 100 | Fixed by the requirement (NFR7.4) |
