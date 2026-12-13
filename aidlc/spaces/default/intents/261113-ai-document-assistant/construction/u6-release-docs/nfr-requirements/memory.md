<!-- INVARIANT: examples are single-line HTML comments so a fresh template parses to total=0 (MEMORY_EMPTY). Do NOT un-comment or split across lines. t100 guards this. -->
> This file is kept up to date automatically while the stage runs.

## Interpretations
<!-- example: 2026-05-29T10:14:32Z — chose REST over GraphQL; the consuming team only needs CRUD, revisit if subscriptions land -->
- 2026-11-29T05:58:00Z — Functional Design did not run for this packaging Unit, so the requirements derive from requirements.md and the team Deployment practice. No questions were put to the owner; defaults chosen: backups are kept and never pruned; the script prints the git tag command and never tags; the evaluation run is a reminder, not a release step.
- 2026-11-29T05:58:00Z — Reviewer follow-ups (READY, iteration 2; reviewed files left unedited), to carry into the later stages: (1) the volume check for the backup skip must look up the Compose-prefixed volume name (for example `<project>_pgdata`, from `docker compose config` or `docker volume ls --filter`), not a bare `pgdata`; (2) the precondition order of NFR12.25 also includes the existing-image check of NFR5.11, which runs before anything changes; (3) the README says the first release (0.1.0, built with the rebuild switch) has no rollback image.

## Deviations
<!-- example: 2026-05-29T10:14:32Z — skipped the optional caching layer the stage prose suggested; the dataset is small enough that it adds risk -->
- 2026-11-29T05:58:00Z — Iteration 1 was NOT-READY (4 Major: backup skip rule, binary dump through PowerShell 5.1, NFR2.9 overclaim, image overwrite). All four were repaired; iteration 2 was READY.

## Deviations
<!-- example: 2026-05-29T10:14:32Z — skipped the optional caching layer the stage prose suggested; the dataset is small enough that it adds risk -->

## Tradeoffs
<!-- example: 2026-05-29T10:14:32Z — picked TDD over BDD this run; the team is unit-first and the domain is well-understood -->

## Open questions
<!-- example: 2026-05-29T10:14:32Z — confirm the retention window with compliance before the next stage hardens the schema -->
