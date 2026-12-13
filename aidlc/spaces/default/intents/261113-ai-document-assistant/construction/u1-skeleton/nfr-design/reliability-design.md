# Reliability Design: u1-skeleton

Implements `construction/u1-skeleton/nfr-requirements/reliability-requirements.md` (NFR5.1–NFR5.3, NFR11.1, NFR12.4, NFR12.5), following ADR-002 and ADR-003 and `construction/u1-skeleton/functional-design/functional-spec.md` (WF1, WF3).

| ID | Design |
|---|---|
| NFR5.1 | Compose defines a named volume `pgdata` for PostgreSQL. The service is stateless; all state lives in the database |
| NFR5.2 | `DocumentLibrary.completeIngestion` is one `@Transactional` method. It locks the document row (`SELECT … FOR UPDATE`), checks the status is `processing`, calls `KnowledgeIndex.storeAll` (same transaction), and sets `ready` with the page count. Any exception rolls everything back, and a separate short transaction then marks the document `failed` |
| NFR5.3 | Flyway runs at startup from `db/migration`. Migrations are never edited after merge |
| NFR11.1 | Every setting is bound through `@ConfigurationProperties` records from environment variables. `.env.example` lists every key |
| NFR12.4 | The gateway wraps model calls. Connection-refused and connect-timeout errors are retried up to `gateway.max-retries` (default 2) with capped exponential backoff (200 ms, then 400 ms), all configurable (NFR design Q1). Read timeouts and HTTP error statuses are not retried. Failures surface as `ModelUnavailableException`, which the ingestion worker turns into `failed`. On the question path, a minimal `@RestControllerAdvice` in the skeleton renders it as RFC 9457 Problem Details (`application/problem+json`, HTTP 503, `code: LLM_UNAVAILABLE`, contract C2), never a stack trace. u2 reuses this shape, and u4's central handler absorbs it into the full catalogue |
| NFR12.5 | `StartupChecks` (an `ApplicationRunner`, ordered after Flyway) runs the probe embedding and compares its length with `embedding.dimension`. It then runs `SELECT DISTINCT embedding_model FROM chunks` and compares the result with the configured model. A mismatch throws, which stops startup with an error naming both values and the re-embedding note |

**Failure domains:** the database and LM Studio. If either is down at startup, the service refuses to start with a clear message. If LM Studio fails at runtime, ingestion fails with a status, and a question returns an error (mapped to 503 in u2).

**Backup:** the release script's `pg_dump` (u6). Not in the skeleton.
