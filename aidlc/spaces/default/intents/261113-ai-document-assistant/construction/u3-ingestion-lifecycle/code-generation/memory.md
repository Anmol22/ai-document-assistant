<!-- INVARIANT: examples are single-line HTML comments so a fresh template parses to total=0 (MEMORY_EMPTY). Do NOT un-comment or split across lines. t100 guards this. -->
> This file is kept up to date automatically while the stage runs.

## Interpretations
<!-- example: 2026-05-29T10:14:32Z — chose REST over GraphQL; the consuming team only needs CRUD, revisit if subscriptions land -->

## Deviations
<!-- example: 2026-05-29T10:14:32Z — skipped the optional caching layer the stage prose suggested; the dataset is small enough that it adds risk -->
- 2026-11-17T14:00:00Z — Watchdog fires on no progress for extraction-timeout (each stillWanted call is progress) instead of a total Future.get timeout; a total timeout would kill long healthy embedding runs. Recorded in ADR-0006.
- 2026-11-17T14:00:00Z — The worker waits for its abandoned extraction thread before claiming the next document, so that document stays pending as infrastructure-specification §1 says; the plan pseudo-code had the wait after the claim.
- 2026-11-17T14:00:00Z — LogSafetyIT cannot produce a real INGESTION retry against the fake gateway; retry log safety is asserted in ModelGatewayTest against the HTTP stub.

## Tradeoffs
<!-- example: 2026-05-29T10:14:32Z — picked TDD over BDD this run; the team is unit-first and the domain is well-understood -->

## Open questions
<!-- example: 2026-05-29T10:14:32Z — confirm the retention window with compliance before the next stage hardens the schema -->
