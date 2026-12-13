<!-- INVARIANT: examples are single-line HTML comments so a fresh template parses to total=0 (MEMORY_EMPTY). Do NOT un-comment or split across lines. t100 guards this. -->
> This file is kept up to date automatically while the stage runs.

## Interpretations
<!-- example: 2026-05-29T10:14:32Z — chose REST over GraphQL; the consuming team only needs CRUD, revisit if subscriptions land -->
- 2026-11-15T11:00:00Z — owner chose 429 LLM_BUSY over 503 for a full chat queue (busy is not down); added LLM_BUSY to the C2 catalogue as an additive code with Retry-After 5.
- 2026-11-15T11:00:00Z — NOT_FOUND token defined as upper-case with no letter/digit/underscore neighbours; narrows BR8.2's "contains" to an exact definition without changing intent.

## Deviations
<!-- example: 2026-05-29T10:14:32Z — skipped the optional caching layer the stage prose suggested; the dataset is small enough that it adds risk -->
- 2026-11-15T11:00:00Z — search signature takes an explicit ready-ID set instead of Optional filter, so readiness cannot be bypassed; C3 allows the extending unit to change it with all callers.

## Tradeoffs
<!-- example: 2026-05-29T10:14:32Z — picked TDD over BDD this run; the team is unit-first and the domain is well-understood -->
- 2026-11-15T11:00:00Z — chat-only bulkhead; embeddings not gated because they are short and ingestion concurrency is already 1.
- 2026-11-15T11:00:00Z — HNSW with raised scan limit over exact filtered search (owner, Q2); exact search kept as the ADR-011 fallback.

## Open questions
<!-- example: 2026-05-29T10:14:32Z — confirm the retention window with compliance before the next stage hardens the schema -->
- 2026-11-15T11:00:00Z — whether SET LOCAL hnsw.* works through the JDBC transaction template unchanged; verify in code generation with the 20k-chunk IT.
