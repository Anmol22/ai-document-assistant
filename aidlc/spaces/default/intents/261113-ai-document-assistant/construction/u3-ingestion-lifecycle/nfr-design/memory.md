<!-- INVARIANT: examples are single-line HTML comments so a fresh template parses to total=0 (MEMORY_EMPTY). Do NOT un-comment or split across lines. t100 guards this. -->
> This file is kept up to date automatically while the stage runs.

## Interpretations
<!-- example: 2026-05-29T10:14:32Z — chose REST over GraphQL; the consuming team only needs CRUD, revisit if subscriptions land -->
- 2026-11-17T00:00:00Z — NFR1.9 "without writing anything" read as: the service writes no row and no file on a rejection; the framework's multipart spool (inside uploadTempDir, deleted at request end) is not counted.
- 2026-11-17T00:00:00Z — NFR6.8 "within one batch" read as: the batch in flight including its retries (worst case about 181 s), per review R-04.

## Deviations
<!-- example: 2026-05-29T10:14:32Z — skipped the optional caching layer the stage prose suggested; the dataset is small enough that it adds risk -->

- 2026-11-17T00:00:00Z — Dropped NFR7.8's mixed memory budget (review R-01): Spring AI's reader exposes no PDFBox memory setting and a scratch file would be a second confidential copy. Replaced by one PDF per worker, a sized heap, and the Q1 limits.
- 2026-11-17T00:00:00Z — u1 NFR7.3 said the reader never runs on a file path; it now opens the server-generated <uploadTempDir>/<id>.pdf. The intent (no user-controlled path) holds.
- 2026-11-17T00:00:00Z — NFR1.8's 2 s target is measured in Build and Test on the reference laptop, not asserted in mvnw verify (flaky).

## Tradeoffs
<!-- example: 2026-05-29T10:14:32Z — picked TDD over BDD this run; the team is unit-first and the domain is well-understood -->
- 2026-11-17T00:00:00Z — Watchdog abandons a thread stuck in PDFBox rather than killing it (Java can't); the queue moves on, the residual CPU/memory use is accepted in ADR-0006 because only the key-holding owner can upload.
- 2026-11-17T00:00:00Z — Replaced u1's ThreadPoolTaskExecutor with IngestionQueue over LinkedBlockingQueue<UUID> so the no-bytes-in-queue rule is testable and skip-on-delete is natural.

## Open questions
<!-- example: 2026-05-29T10:14:32Z — confirm the retention window with compliance before the next stage hardens the schema -->
