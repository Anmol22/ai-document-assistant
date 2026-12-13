# Performance Design: u1-skeleton

Implements `construction/u1-skeleton/nfr-requirements/performance-requirements.md` (NFR1.1–NFR1.3, NFR12.1–NFR12.3) per `tech-stack-decisions.md` (ADR-008) and `construction/u1-skeleton/functional-design/functional-spec.md` (WF5).

| ID | Design |
|---|---|
| NFR1.1 | The question endpoint measures elapsed time with a monotonic clock (`System.nanoTime`) from controller entry to response, logging `question.completed requestId=… durationMs=… chunks=… citations=…`. The smoke script also prints the client-side time |
| NFR1.2 | `QuestionAnswering` calls `ModelGateway.embed` once (single text) and `ModelGateway.chat` once. A unit test with a counting fake gateway asserts exactly 1 and 1 |
| NFR1.3 | The prompt builder takes at most `topK` chunks. Chunk length is bounded by `chunkSize` plus at most one sentence's boundary allowance; the chunker never exceeds `chunkSize` + 200 characters. A unit test asserts the prompt's context length is at most `topK × (chunkSize + 200)` |
| NFR12.1 / NFR12.2 | The gateway builds its HTTP request factory with a 5 s connect timeout, a 30 s read timeout for chat, and a 60 s read timeout for embeddings. All are configurable. Separate request factories mean the two limits never mix |
| NFR12.3 | No server-side request deadline is applied to the question endpoint. The p95 is computed by the u5 evaluation from client-side timings |

**Performance budget (indicative, measured in B1 and B5):** question embedding under 0.5 s, vector search under 0.2 s at the skeleton's scale, generation dominating the rest. The 15 s p95 is measured, not enforced.

**Pooling:** HikariCP (Spring Boot default) for the database. The HTTP client reuses connections to LM Studio across calls.
