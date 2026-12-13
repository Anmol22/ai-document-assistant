# Reliability Requirements: u2-grounded-answering

Sources: `inception/requirements-analysis/requirements.md` (NFR5, NFR12, FR6.4), `construction/u2-grounded-answering/functional-design/rules.md` (BR9.1–BR9.3, BR8.4) and `functional-spec.md` (WF-A, Clarification recorded), `inception/contract-design/contract-summary.md` (C2 `LLM_UNAVAILABLE`, C5), and `nfr-requirements-questions.md` (Q1).

## Availability

There is no formal availability SLO. v1 is a laptop service used by one team. The reliability goal is honest failure: a question gets either a correct answer, an honest not-found, or a clear `503`, never a hang and never a guess.

## Requirements

| ID | Requirement | Verified by |
|---|---|---|
| NFR12.7 | Any failure of the question's embedding call or chat call maps to `503 LLM_UNAVAILABLE`. That covers unreachable, connection failure after the gateway's bounded retries, timeout, an HTTP error status, and a malformed response body. No partial answer is returned (BR9.1) | Unit tests with the fake gateway raising each failure; one stubbed-server test end to end |
| NFR12.8 | A question that fails is bounded by the timeouts in NFR12.6: about 41 s worst case, about 5 s when LM Studio is down and refuses connections (BR9.2) | Stubbed-server timing test, asserting an upper bound only |
| NFR12.9 | Validation errors, unknown document IDs and the no-searchable-documents answer work while LM Studio is down, because they are decided before any model call (BR9.3). A question that needs embedding while LM Studio is down gets `503`, not a not-found answer | Unit tests with a gateway that fails every call |
| NFR12.10 | An empty chat reply, a reply that is blank once label markers are removed, or a reply the model stopped early (finish reason `length`) is treated as not-found, never as an answer (BR8.4) | Unit tests for each case |
| NFR5.4 | A question reads committed data only. A document deleted or finishing ingestion during a question changes nothing, because its chunks only exist while it is `ready` (u1 BR3.1) | Code review; existing atomic-ready integration test |

## Graceful degradation

| Dependency down | Behaviour |
|---|---|
| LM Studio | `503 LLM_UNAVAILABLE` for questions that need a model. Validation, unknown IDs and no-searchable-documents still answer |
| PostgreSQL | `500 INTERNAL_ERROR` through the central handler (u4). No retry in u2 |
