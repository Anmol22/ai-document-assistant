# CI/CD Pipeline: u6-release-docs

Sources: `nfr-design/security-design.md`, `infrastructure-specification.md` and `monitoring-design.md` in this stage, `nfr-requirements/tech-stack-decisions.md`, the u5 `infrastructure-design/cicd-pipeline.md`, and the team's Deployment and Testing Posture practices.

There is no CI server and no staging environment. The pipeline is the commands the owner runs on the laptop; the release script is the one place where they are chained.

## The commands and what each proves

| Command | When | Proves |
|---|---|---|
| `mvnw.cmd verify` (root) | every change before merge (team Way of Working) | formatting, the service's unit and integration tests, the 80% floor, and, new in this Unit, the release-shape text tests (`dev.docassistant.release`): scripts, compose ports, ignore files, `.env.example`, README. The existing 505 tests stay unchanged and green |
| `mvnw.cmd -f evaluation/pom.xml verify` | before merge when `evaluation/` changed, and in every release | the evaluation module's format, tests and 80% floor (a JDK only) |
| `scripts/verify-unit.ps1` | the Construction Verification Command at each Unit checkpoint | root verify, module verify, stack up, readiness and the smoke check. Unchanged by this Unit except that its smoke step now leaves a pre-existing sample in place (NFR7.26) |
| `scripts/release.ps1 -Version x.y.z` (or `release.sh x.y.z`) | the owner's explicit deploy action | seven steps in order and stopping at the first failure: preconditions, verify, build, backup, deploy, ready, smoke (see `infrastructure-specification.md`) |
| `scripts/evaluate.ps1` | before tagging, and after any model or prompt change | the measured targets NFR1, NFR3, NFR4. The release prints the reminder; it does not run it (needs LM Studio and a quiet machine) |

## Release procedure (what the README says)

1. Run the evaluation command; read the report. A FAIL is a finding, not something the release fixes.
2. Run `scripts/release.ps1 -Version <x.y.z>` (add `-AllowRebuild` only for the first release `0.1.0`, whose tag development builds already used).
3. On `release: PASSED`, tag: `git tag -a v<x.y.z> -m "release <x.y.z>"`, then push `main` and the tag (the owner's explicit step).
4. If it fails: read the failing step line; use the rollback section.

## Merge and promotion

Trunk-based: `main` only; a Bolt branch is squash-merged after the owner's checkpoint approval and a green root `verify`. Promotion does not exist (one environment). Versions are git tags on `main`; the image tag equals the version.

## What this Unit adds to the build

| Item | Detail |
|---|---|
| Root tests | `ReleaseScriptShapeTest`, `ReleaseSafetyTest`, `ReleaseConfigTest`, `ReadmeTest` in `src/test/java/dev/docassistant/release/`. Plain JUnit 5 text tests; no Spring context, no Docker, no network. Each has a happy path and at least two failure cases built from fixture strings |
| Concrete patterns | `ReleaseScriptShapeTest`: the `release: [N/7] <name>` banner lines extracted by a regular expression from both scripts and compared; for every line that starts a native command (`docker`, `mvnw`, `curl`, `pg_`), the next non-blank line contains `$LASTEXITCODE` (PowerShell) or the command is in an `if !` / `||` form (shell). `ReleaseSafetyTest`: forbidden words by regular expression over the script text; a key variable name (`apiKey`, `API_KEY`, `DB_PASSWORD`) must not appear on a line with `Write-Host`, `Write-Output`, `echo` or `printf`, and not inside an argument of a native command; every `-X DELETE` or delete call in a smoke script sits after a branch tested against the accepted-upload status |
| Failure injection | Each test class also runs its checks over deliberately broken fixture text, to prove the check can fail |
| Smoke scripts | Changed for NFR7.26 and the key-on-command-line finding: the key goes to `curl` through a temporary `--config` file; the sample is deleted only after this run's own accepted upload, in a `finally`/`trap`, so a failure after upload does not leave it behind. `verify-unit.ps1` benefits without change |
| Real proof | Code Generation Step 12 records one live release of a throwaway version, a bad-version run (exit `2`, no change), a repeated version (refused, exit `2`), and the dump listed with `pg_restore --list` |

## Later (optional)

A GitHub Actions job running `mvnw verify` and the module's `verify` is safe (they need Docker and a JDK only). It must never deploy and never run the evaluation command, since neither the laptop nor LM Studio is reachable from it (team Deployment).
