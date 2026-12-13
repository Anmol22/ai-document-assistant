# Performance Requirements: u1-skeleton

Sources: `inception/requirements-analysis/requirements.md` (NFR1, NFR12), `construction/u1-skeleton/functional-design/functional-spec.md` (WF3, WF5) and `rules.md`, `inception/contract-design/contract-summary.md` (C5), and `nfr-requirements-questions.md` (Q2).

| ID | Requirement | Target | Verified by |
|---|---|---|---|
| NFR1.1 | The skeleton records the end-to-end answer time of every question, from request in to response out | Logged in milliseconds per request ID. The skeleton has no pass/fail threshold. The 15 s p95 is judged by the evaluation in u5 | Log assertion in an integration test; smoke script prints the time |
| NFR1.2 | The question path embeds the question once and calls the chat model once | 1 embedding call and 1 chat call per question | Unit test with a fake gateway counting calls |
| NFR1.3 | The prompt carries at most `topK` chunks (default 5), each of at most about `chunkSize` characters (default 1,000) | Bounds the prompt to about 5,000 characters of context, so it fits a 7–8B model's context window within the latency budget | Unit test on prompt building |
| NFR12.1 | Chat calls time out after a configurable limit | Default 30 s. Connect timeout 5 s | Test against a stubbed slow server |
| NFR12.2 | Embedding calls time out after a configurable limit per batch | Default 60 s. Connect timeout 5 s | Test against a stubbed slow server |
| NFR12.3 | The p95 target is measured, never enforced as a timeout | A correct but slow answer completes and is recorded | Design rule, owner's Q2 rationale |

The skeleton does not set an ingestion-time target. The first timing of an 800-page PDF is measured in u3 (bolt plan B2).
