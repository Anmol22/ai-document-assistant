# Observability Design: u1-skeleton

Implements `construction/u1-skeleton/nfr-requirements/observability-requirements.md` (NFR8.1–NFR8.4), with logging per team Code Style.

| ID | Design |
|---|---|
| NFR8.1 | SLF4J with parameterised messages. Content-bearing objects (documents, chunks, questions, answers) have no `toString` that prints text: records override `toString` to show IDs and lengths only. A log-capture test with sentinel strings asserts no leak |
| NFR8.2 | The ingestion worker logs `ingestion.started documentId=…`, `ingestion.extracted documentId=… pages=…`, `ingestion.completed documentId=… chunks=… durationMs=…`, and `ingestion.failed documentId=… reason=…` |
| NFR8.3 | Answering logs `retrieval.result chunkId=… score=…` for each retrieved chunk, then `question.completed durationMs=… citations=…` |
| NFR8.4 | Startup logs `config chatModel=… embeddingModel=… embeddingDimension=… allowedHosts=[…]`. The key is never printed |

**Format:** plain text console logs in the skeleton. Request-ID MDC propagation (`X-Request-Id`) and the health endpoint are added by u4.

**SLI:** per-request `durationMs` on `question.completed`, which u5 aggregates into the p95.
