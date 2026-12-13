<!-- INVARIANT: examples are single-line HTML comments so a fresh template parses to total=0 (MEMORY_EMPTY). Do NOT un-comment or split across lines. t100 guards this. -->
> This file is kept up to date automatically while the stage runs.

## Interpretations
<!-- example: 2026-05-29T10:14:32Z — chose REST over GraphQL; the consuming team only needs CRUD, revisit if subscriptions land -->
- 2026-11-29T06:06:00Z — Reviewer follow-ups (READY, iteration 1; reviewed files left unedited), decided here for the Code Generation plan, which the owner approves. MAJOR 1: step 1 also checks LM Studio before anything is stopped: when `app` is running, its health must show `lmStudio` up (a `DEGRADED` or `DOWN` report fails with exit 2 and names the component, "start LM Studio"); when `app` is not running the check is skipped with one line. Step 6 prints the component names for `DEGRADED` as well as `DOWN`. MAJOR 2: recovery after a failure at step 5, 6 or 7. The README gets a "If a release fails after the deploy" section: the new app is already running; fix the cause (usually LM Studio), then re-run `docker compose up -d --no-build` with the same version and the smoke script by hand, or re-run the release with `-AllowRebuild` (allowed for any version, not only 0.1.0, and announced); or roll back. The history log marks the failed attempt. Minors: (a) the unsafe-command scan uses word boundaries (`\brmi\b`) and covers the helper `sh` file too; (b) the exit-status check is a counted rule (each native call is followed within 3 lines by a status test, or sits in an `if`/`||` form), not "the next line"; (c) `docker image ls -q <ref>` replaces `docker image inspect`; container state is read with `docker compose ps -a --format json` parsed for both array and one-object-per-line output, or with `docker inspect -f`; the curl config file is ASCII, escapes `\` and `"`, and the `-F file=@path` stays on the command line (a path, not a secret); (d) step 4 uses `docker compose up -d db` then waits for healthy, and step 5 uses `up -d --no-build`; (e) the script changes to the repository root first; it warns (does not fail) when `git status --porcelain` shows uncommitted changes in a repository that has commits; `docker compose stop -t 30 app` gives an ingestion in progress more time.

## Deviations
<!-- example: 2026-05-29T10:14:32Z — skipped the optional caching layer the stage prose suggested; the dataset is small enough that it adds risk -->

## Tradeoffs
<!-- example: 2026-05-29T10:14:32Z — picked TDD over BDD this run; the team is unit-first and the domain is well-understood -->

## Open questions
<!-- example: 2026-05-29T10:14:32Z — confirm the retention window with compliance before the next stage hardens the schema -->
