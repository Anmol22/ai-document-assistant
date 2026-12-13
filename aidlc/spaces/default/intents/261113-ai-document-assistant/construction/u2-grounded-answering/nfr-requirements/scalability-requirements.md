# Scalability Requirements: u2-grounded-answering

Sources: `inception/requirements-analysis/requirements.md` (NFR6), `construction/u2-grounded-answering/functional-design/functional-spec.md` (WF-A) and `rules.md` (BR7.2–BR7.4), and `inception/contract-design/contract-summary.md` (C3, C4).

## Load projection

- **Users:** one internal team, a handful of people asking questions interactively, so a few concurrent questions at most.
- **Library:** at the NFR6 bound, about 50 documents and 40,000 pages, which is roughly 60,000 to 120,000 chunks of 768 dimensions.
- **Throughput:** the chat model is the bottleneck. LM Studio serves one generation at a time on one GPU, so concurrent questions queue at LM Studio, not in the service.

## Requirements

| ID | Requirement | Verified by |
|---|---|---|
| NFR6.4 | Search stays index-backed at the NFR6 bound, with and without a `documentIds` filter. The HNSW index serves both, and iterative scans keep a narrow filter from shrinking results (BR7.4) | Query-plan check in the integration test (index scan, not a sequential scan) |
| NFR6.5 | Scope resolution reads document statuses by ID (the primary key) for a filter, or one ready-existence check for the whole library. It never scans chunk rows (BR7.2, BR7.3) | Integration test; code review |
| NFR6.6 | Questions are stateless and run on the servlet request thread. No per-question state is kept after the response | Code review |

## Not in scope

- No horizontal scaling. v1 runs one service instance on the laptop.
- No request queueing or rate limiting in the service. LM Studio's own serialisation is the limit, and each question is bounded by NFR12.6.
