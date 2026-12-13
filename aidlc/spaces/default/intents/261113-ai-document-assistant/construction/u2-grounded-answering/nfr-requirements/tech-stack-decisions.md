# Tech Stack Decisions: u2-grounded-answering

Sources: the u1 tech stack (unchanged), `inception/requirements-analysis/requirements.md` (FR4.3, NFR12), `construction/u2-grounded-answering/functional-design/functional-spec.md` and `rules.md`, `inception/contract-design/contract-summary.md` (C3), and `nfr-requirements-questions.md` (Q1).

u2 adds no new library, framework or runtime. Everything runs on the u1 stack: Java 21, Spring Boot 4.1.x, Spring AI 2.0.x through the gateway, PostgreSQL with pgvector 0.8.x, and plain JDBC.

| Area | Decision | Rationale |
|---|---|---|
| Filtered vector search | pgvector iterative index scans (`hnsw.iterative_scan = relaxed_order`), set for the search transaction only, and the results re-sorted by similarity in the query | FR4.3, NFR1.6. `relaxed_order` returns more rows than `strict_order` for narrow filters, and re-sorting restores exact order over the returned rows. pgvector ≥ 0.8 is already pinned (`pgvector/pgvector:0.8.7-pg17`) |
| Similarity score | Score = 1 − cosine distance, in [0, 1] for these embeddings. The threshold compares against this score | Matches u1's `RetrievedChunk.score`; the threshold is defined in similarity, not distance |
| Readiness lookup | Extend the DocumentLibrary interface (contract C3 allows additions by the extending Unit) with `Set<UUID> readyIds(Set<UUID> ids)` and `boolean hasReady()`. The KnowledgeIndex search takes the resolved ready IDs as its filter | BR7.2, BR7.3, NFR6.5. Status belongs to DocumentLibrary, and deriving readiness from chunk presence would couple the two components |
| Question-embedding timeout | A separate configurable timeout for question embeddings, default 10 s, alongside the existing chat (30 s), ingestion embedding (60 s) and connect (5 s) timeouts. The gateway exposes a single-text `embedQuery` that uses it | NFR12.6, Q1 |
| Reply interpretation | Plain Java regular expressions for the closed label grammar (NFR3.3) and the whole-word `NOT_FOUND` token (NFR3.6) | No library is needed, and the grammar is small enough to test exhaustively |
| Chat finish reason | The gateway returns the chat text together with the finish reason, so a `length` stop can be treated as not-found (NFR12.10) | The OpenAI-compatible response carries `finish_reason` |
| Request validation | Jakarta Bean Validation on the request record for presence and size, plus explicit checks for code-point length and `documentIds` rules. Errors are typed exceptions carrying C2 codes | Team Code Style: records, typed errors, one central handler |
