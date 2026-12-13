<!-- INVARIANT: examples are single-line HTML comments so a fresh template parses to total=0 (MEMORY_EMPTY). Do NOT un-comment or split across lines. t100 guards this. -->
> This file is kept up to date automatically while the stage runs.

## Interpretations
<!-- example: 2026-05-29T10:14:32Z — chose REST over GraphQL; the consuming team only needs CRUD, revisit if subscriptions land -->

## Deviations
<!-- example: 2026-05-29T10:14:32Z — skipped the optional caching layer the stage prose suggested; the dataset is small enough that it adds risk -->

## Tradeoffs
<!-- example: 2026-05-29T10:14:32Z — picked TDD over BDD this run; the team is unit-first and the domain is well-understood -->

## Open questions
- 2026-11-28T09:12:00Z — review (READY) majors for NFR Design and Code Generation: Actuator serves /actuator/health/{component} by default and no property turns that off, so NFR7.14's 404 needs a mechanism (a web extension or filter); and a probe that outlives healthProbeTimeout (for example waiting on the connection pool's 30 s default) must be defined as no longer in flight while still bounded so it cannot hold a second connection.
- 2026-11-28T09:12:00Z — review minors: extend NFR7.11 spellings (trailing slash, leading //, backslash, %2e, method override); a blank or short key is already refused at startup by u1 BR5.3; NFR12.18 should use a fake clock or a tolerance; start-up validation for the two new settings.
<!-- example: 2026-05-29T10:14:32Z — confirm the retention window with compliance before the next stage hardens the schema -->
