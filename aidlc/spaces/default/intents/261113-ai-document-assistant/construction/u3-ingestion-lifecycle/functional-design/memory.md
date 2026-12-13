<!-- INVARIANT: examples are single-line HTML comments so a fresh template parses to total=0 (MEMORY_EMPTY). Do NOT un-comment or split across lines. t100 guards this. -->
> This file is kept up to date automatically while the stage runs.

## Interpretations
<!-- example: 2026-05-29T10:14:32Z — chose REST over GraphQL; the consuming team only needs CRUD, revisit if subscriptions land -->
- 2026-11-15T12:10:00Z — owner chose to ignore the declared Content-Type (Q3), narrower than FR1.2's "content type and signature"; recorded in functional-spec "Decisions recorded".
- 2026-11-15T12:10:00Z — owner refined Q5: retry connection errors and 5xx, never 429 (backpressure); 429 fails the batch -> EMBEDDING_UNAVAILABLE.

## Deviations
<!-- example: 2026-05-29T10:14:32Z — skipped the optional caching layer the stage prose suggested; the dataset is small enough that it adds risk -->
- 2026-11-15T12:10:00Z — rule groups BR11-BR15 continue after u2 so IDs stay unique service-wide.

## Tradeoffs
<!-- example: 2026-05-29T10:14:32Z — picked TDD over BDD this run; the team is unit-first and the domain is well-understood -->
- 2026-11-15T12:10:00Z — hard delete (row removed) rather than a deleted status; frees the hash naturally and keeps listing simple.

## Open questions
<!-- example: 2026-05-29T10:14:32Z — confirm the retention window with compliance before the next stage hardens the schema -->
- 2026-11-15T12:10:00Z — the temp dir inside the container is ephemeral; acceptable because restart already fails pending documents (FR2.10).
