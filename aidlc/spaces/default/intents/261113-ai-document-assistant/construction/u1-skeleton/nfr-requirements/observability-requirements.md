# Observability Requirements: u1-skeleton

Sources: `inception/requirements-analysis/requirements.md` (NFR8, FR6.3), `construction/u1-skeleton/functional-design/functional-spec.md`, and team Code Style (logging).

| ID | Requirement | Verified by |
|---|---|---|
| NFR8.1 | Logs never contain document, chunk or question text, excerpts, answers or the API key (see security-requirements) | Log-capture test |
| NFR8.2 | Each ingestion logs its document ID, status changes, page count, chunk count and duration | Log assertion in the ingestion integration test |
| NFR8.3 | Each question logs the retrieved chunk IDs with their similarity scores, the number of citations and the end-to-end duration | Log assertion in the answering test |
| NFR8.4 | Startup logs the effective model names, the embedding dimension and the allowed hosts, but never the API key | Startup log assertion |

**Health and request IDs:** the health endpoint and request-ID propagation are delivered by u4. The skeleton relies on the smoke script for liveness.

**SLI used later:** end-to-end answer latency per request (NFR1.1), which the u5 evaluation aggregates into the p95.
