<!-- INVARIANT: examples are single-line HTML comments so a fresh template parses to total=0 (MEMORY_EMPTY). Do NOT un-comment or split across lines. t100 guards this. -->
> This file is kept up to date automatically while the stage runs.

## Interpretations
<!-- example: 2026-05-29T10:14:32Z — chose REST over GraphQL; the consuming team only needs CRUD, revisit if subscriptions land -->
- 2026-11-28T09:10:00Z — the owner took the recommended option on all four design questions (Q1 B, Q2 B, Q3 A, Q4 A) in one reply.
- 2026-11-28T09:10:00Z — request ID format (1 to 64 of A-Za-z0-9._-) is my default; FR6.2 says only "well-formed". Listed under Assumptions in the functional spec.
- 2026-11-28T09:10:00Z — added NOT_FOUND and METHOD_NOT_ALLOWED to the error catalogue so Spring's default error body never reaches a caller; additive within v1.

## Deviations
<!-- example: 2026-05-29T10:14:32Z — skipped the optional caching layer the stage prose suggested; the dataset is small enough that it adds risk -->

## Tradeoffs
<!-- example: 2026-05-29T10:14:32Z — picked TDD over BDD this run; the team is unit-first and the domain is well-understood -->
- 2026-11-28T09:10:00Z — LM Studio health cached 10 s: protects LM Studio from unauthenticated callers, at the cost of up to 10 s delay showing a recovery.
- 2026-11-28T09:10:00Z — an unknown path without a key answers 401, not 404, so an unauthenticated caller cannot map the paths.

## Open questions
- 2026-11-28T09:08:00Z — review (READY) left two major points for NFR/Code Generation to settle: how the 2 s LM Studio probe bound is enforced (ModelGateway.isReachable() takes no timeout; it must not take the one-at-a-time chat slot) and whether health is Actuator with a custom DEGRADED mapping or a custom controller; and the live database probe on a public endpoint can drain the shared connection pool (cap probe concurrency or share the in-flight result).
- 2026-11-28T09:08:00Z — review minor points: AC4.4.1 needs a rule that the API description lists every operation; the question body-size filter order vs the key check (a 413 must not precede a 401); the log pattern must print the request ID; tests for non-GET and encoded spellings on exempt paths.
<!-- example: 2026-05-29T10:14:32Z — confirm the retention window with compliance before the next stage hardens the schema -->
