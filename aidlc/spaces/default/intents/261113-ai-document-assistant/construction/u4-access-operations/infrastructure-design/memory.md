<!-- INVARIANT: examples are single-line HTML comments so a fresh template parses to total=0 (MEMORY_EMPTY). Do NOT un-comment or split across lines. t100 guards this. -->
> This file is kept up to date automatically while the stage runs.

## Interpretations
<!-- example: 2026-05-29T10:14:32Z — chose REST over GraphQL; the consuming team only needs CRUD, revisit if subscriptions land -->

- 2026-11-28T09:22:00Z — correction to infrastructure-specification section 5: the runtime image (eclipse-temurin:21-jre) DOES have curl and wget, so "no HTTP client tool" is wrong. The real reason for no Compose healthcheck on app: health answers 503 when LM Studio is down (DEGRADED), so a healthcheck would have to accept 200 and 503, and restart policies would gain nothing from it. The release script's smoke check (u6) treats a non-200 health answer as a failure on purpose. Code Generation does not add a healthcheck.
- 2026-11-28T09:22:00Z — Code Generation test details from the review: assert the Swagger UI page and assets reference no external host (instead of "network blocked"); the Compose test must handle the long-form ports syntax and reject 0.0.0.0, an unprefixed 8080:8080, and extra entries. scripts/smoke.ps1 does not call health today.

## Deviations
<!-- example: 2026-05-29T10:14:32Z — skipped the optional caching layer the stage prose suggested; the dataset is small enough that it adds risk -->

## Tradeoffs
<!-- example: 2026-05-29T10:14:32Z — picked TDD over BDD this run; the team is unit-first and the domain is well-understood -->

## Open questions
<!-- example: 2026-05-29T10:14:32Z — confirm the retention window with compliance before the next stage hardens the schema -->
