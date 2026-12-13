<!-- INVARIANT: examples are single-line HTML comments so a fresh template parses to total=0 (MEMORY_EMPTY). Do NOT un-comment or split across lines. t100 guards this. -->
> This file is kept up to date automatically while the stage runs.

## Interpretations
<!-- example: 2026-05-29T10:14:32Z — chose REST over GraphQL; the consuming team only needs CRUD, revisit if subscriptions land -->
- 2026-11-29T06:02:00Z — Reviewer follow-ups (READY, iteration 1; reviewed files left unedited). These are decisions for the Code Generation plan, which the owner approves. MAJOR 1: `smoke.ps1` and `smoke.sh` pass the API key on a `curl` command line (`-H "X-API-Key: ..."`), which shows in the process list and breaks NFR7.23. Fix in the plan: the smoke scripts pass headers through a temporary config file or stdin (`curl --config`/`-H @file`) or use `Invoke-RestMethod` where multipart is not needed, and the test scans both smoke scripts too. MAJOR 2: the old `app` serves writes between the dump and the deploy. Fix in the plan: order the deploy as build the new image first (`docker compose build app`), then stop `app`, dump, then `up -d`; so no write lands after the dump. Document the short downtime in the README. Minors for the plan: (a) portability: parse `docker compose config --format json` in sh with `docker compose config --format json | sed` or avoid it by using `docker compose ls` or `COMPOSE_PROJECT_NAME`; pass the dump command to `sh -c` with single quotes safe on PowerShell 5.1 (a here-string or a temp script copied in), set `MSYS_NO_PATHCONV=1` in the shell script for `/tmp` paths, and do not combine `$ErrorActionPreference='Stop'` with native stderr redirection; (b) the readiness poll uses `curl.exe` (not `Invoke-WebRequest`, which throws on 503) and prints only the status code and the status word, with component names read from the body fields `db` and `lmStudio` statuses only; (c) `.env.example` `APP_VERSION` is documented as the version a plain `docker compose up` uses, and the rollback line has a PowerShell form (`$env:APP_VERSION='x'; docker compose up -d`) beside the POSIX form; (d) smoke deletes its sample on every exit after a 202 upload (a trap or `finally`), so a failure after upload does not leave it behind; (e) the readiness loop treats a `restarting` app as failed after a short grace; (f) each text test names concrete patterns; (g) step numbers 1 to 6 are used everywhere (step 1 preconditions, 2 verify, 3 backup, 4 deploy, 5 ready, 6 smoke).

## Deviations
<!-- example: 2026-05-29T10:14:32Z — skipped the optional caching layer the stage prose suggested; the dataset is small enough that it adds risk -->

## Tradeoffs
<!-- example: 2026-05-29T10:14:32Z — picked TDD over BDD this run; the team is unit-first and the domain is well-understood -->

## Open questions
<!-- example: 2026-05-29T10:14:32Z — confirm the retention window with compliance before the next stage hardens the schema -->
