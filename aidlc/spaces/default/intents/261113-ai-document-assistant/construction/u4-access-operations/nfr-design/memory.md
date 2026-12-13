<!-- INVARIANT: examples are single-line HTML comments so a fresh template parses to total=0 (MEMORY_EMPTY). Do NOT un-comment or split across lines. t100 guards this. -->
> This file is kept up to date automatically while the stage runs.

## Interpretations
<!-- example: 2026-05-29T10:14:32Z — chose REST over GraphQL; the consuming team only needs CRUD, revisit if subscriptions land -->

- 2026-11-28T09:19:00Z — NFR Design overrides the "Actuator with only health exposed" row of nfr-requirements/tech-stack-decisions.md: Actuator is NOT added. A single HealthController serves /actuator/health. Reason: Actuator serves /actuator/health/{component} and no property removes it, and the pom has no Actuator. Code Generation follows this stage, not that row.
- 2026-11-28T09:19:00Z — the health database probe is one deadline, but the probe thread can run to about 3 s (2 s connection wait then a 1 s query floor) while the caller answers at 2.5 s; Code Generation should tighten the connection wait to healthProbeTimeout minus the query floor, and make sure an abandoned probe returns its connection before the next probe starts.

## Deviations
<!-- example: 2026-05-29T10:14:32Z — skipped the optional caching layer the stage prose suggested; the dataset is small enough that it adds risk -->

## Tradeoffs
<!-- example: 2026-05-29T10:14:32Z — picked TDD over BDD this run; the team is unit-first and the domain is well-understood -->

## Open questions
<!-- example: 2026-05-29T10:14:32Z — confirm the retention window with compliance before the next stage hardens the schema -->
