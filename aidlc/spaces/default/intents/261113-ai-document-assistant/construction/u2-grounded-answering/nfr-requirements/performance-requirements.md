# Performance Requirements: u2-grounded-answering

Sources: `inception/requirements-analysis/requirements.md` (NFR1, NFR6, NFR12), `construction/u2-grounded-answering/functional-design/functional-spec.md` (WF-A steps A1–A13) and `rules.md` (BR7, BR9), `inception/contract-design/contract-summary.md` (C5), and `nfr-requirements-questions.md` (Q1).

## Latency budget for one question

The target is NFR1: p95 end-to-end ≤ 15 s on the reference laptop, measured by the u5 evaluation run.

| Step (WF-A) | Budget at p95 | Notes |
|---|---|---|
| A1–A5 validation and scope | ≤ 50 ms | One indexed status lookup; no model call |
| A6 question embedding | ≤ 1 s | One short text |
| A7 filtered vector search | ≤ 300 ms | HNSW with iterative scans, at the NFR6 bound of about 40,000 pages |
| A9–A10 prompt and chat | ≤ 13 s | At most topK sources of about 1,000 characters each |
| A11–A13 interpretation and response | ≤ 50 ms | String processing only |

## Requirements

| ID | Requirement | Verified by |
|---|---|---|
| NFR1.4 | A question makes at most one embedding call and at most one chat call. The no-searchable-documents and unknown-ID answers make none, and the below-threshold answer makes no chat call (BR7.3, BR7.6) | Unit tests counting gateway calls per outcome |
| NFR1.5 | The prompt holds at most `topK` sources (default 5, maximum 20). Only sources at or above the relevance threshold are sent (BR7.5) | Unit test on prompt building |
| NFR1.6 | A filtered search returns up to `topK` chunks when that many qualifying chunks exist in the selected documents, without a full table scan. Iterative index scans are enabled for the search, and the result is ordered by similarity, highest first (BR7.4) | Integration test: a narrow filter over a larger library returns `topK` rows from the selected document, in descending score order |
| NFR1.7 | Validation, the unknown-ID check and scope resolution finish in under 50 ms at p95, with no model call | Unit tests; timing logged per question |
| NFR12.6 | The question embedding has its own timeout, default 10 s and configurable, separate from the 60 s ingestion embedding timeout. Chat keeps 30 s and connect keeps 5 s. Worst case for a question before `503` is therefore about 10 s + 30 s plus under 1 s of connection retries, about 41 s (Q1) | Gateway test with a stubbed slow server for each call |

## Resource constraints

- Each question holds only its sources in memory, at most 20 × about 1,000 characters. There is no cache.
- Reference hardware and the 15 s target are unchanged from u1 (RTX 3080 laptop GPU; LM Studio serves both models).
