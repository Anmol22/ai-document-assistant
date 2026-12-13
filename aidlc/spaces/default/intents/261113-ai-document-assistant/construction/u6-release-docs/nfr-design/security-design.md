# Security and Release Design: u6-release-docs

Sources: `construction/u6-release-docs/nfr-requirements/security-requirements.md` and `tech-stack-decisions.md` (NFR2.9, NFR5.9 to NFR5.11, NFR7.22 to NFR7.26, NFR8.24, NFR9.4, NFR10.3, NFR11.3, NFR11.4, NFR12.24 to NFR12.26) with the diary follow-ups of that stage, `inception/contract-design/contract-summary.md` (the health and document endpoints the release calls), the existing `docker-compose.yml`, `.env.example`, `scripts/smoke.ps1`, `scripts/smoke.sh`, `scripts/verify-unit.ps1`, and `HealthController` (`GET /actuator/health`, no key needed, HTTP 200 when both components are up).

This Unit has no `functional-spec` (Functional Design did not run for it) and no application logic, so there are no components or patterns to design beyond the release script's flow, how it handles the secrets and the backup, and the checks that keep the release files from drifting. The sections below are what Code Generation builds.

## 1. The release script: shape and exit codes

`scripts/release.ps1 -Version <MAJOR.MINOR.PATCH> [-BaseUrl <url>] [-AllowRebuild]` and its twin `scripts/release.sh <version> [--base-url <url>] [--allow-rebuild]`. Same steps, step names and messages (NFR10.3).

| Exit | Meaning |
|---|---|
| `0` | every step passed |
| `1` | a step failed; the line `release: FAILED - step <n> <name>: <reason>` names it and nothing after it ran (NFR12.24) |
| `2` | could not start: a precondition failed before any change (NFR12.25) |

Every line starts with `release:` and carries only step names, the version, file names, counts, durations, HTTP status codes and error codes (NFR8.24). A shared `Fail` function writes the failure line and exits; a check on the exit status follows every external command. Strict mode (`$ErrorActionPreference = 'Stop'`, `set -eu`) is on.

| Step | Name | What it does |
|---|---|---|
| 0 | `preconditions` | In order, each failure exits `2` and changes nothing: the version matches `^\d+\.\d+\.\d+$`; `.env` exists and holds non-blank `API_KEY`, `DB_USER` and `DB_PASSWORD` (the failure names the setting, never a value); `docker info` answers; the image `doc-assistant:<version>` does not exist, unless the rebuild switch is given, in which case the line `release: WARNING - rebuilding <version>; its earlier image is replaced and cannot be a rollback target` is printed (NFR5.11) |
| 1 | `verify` | `mvnw verify` at the root, then `mvnw -f evaluation/pom.xml verify`. Either non-zero status fails the step (NFR12.24) |
| 2 | `backup` | Section 3 (NFR5.9) |
| 3 | `deploy` | Records the version of the running `app` container's image for the rollback line (or `none`); then `docker compose up -d --build` with `APP_VERSION=<version>` set in the script process only, restored afterwards, so the compose default and `.env` are untouched. The image is `doc-assistant:<version>` (NFR5.11) |
| 4 | `ready` | Polls `GET <BaseUrl>/actuator/health` every 2 seconds for up to 120 seconds (NFR12.26). A running `app` container is checked on each pass; an exited container prints `docker compose logs app` and fails. Ready means HTTP 200 and a body whose `status` is `UP` |
| 5 | `smoke` | Runs `scripts/smoke.ps1` (or `smoke.sh`) with the same `BaseUrl`; its own status fails the step |

After step 5 passes the script prints `release: PASSED - <version>`, the rollback line (`previous image: doc-assistant:<x>` or `none`), the git tag command for the owner (`git tag -a v<version> -m "release <version>"`; the script never runs it, NFR5.11 decision), and the reminder that the evaluation command (`scripts/evaluate.ps1`) is run by hand before the tag. The 120-second readiness limit is the same figure `verify-unit.ps1` uses.

**Why health, not the 404 probe.** `verify-unit.ps1` waits with a request for a missing document, which needs the API key on a command line. The health endpoint needs no key, so the release holds the key only for the smoke script (which already handles it), and a health failure points at LM Studio or the database by name (the report names each component).

## 2. Secrets and output (NFR7.23, NFR8.24, NFR7.25)

- `release.ps1`/`release.sh` read `.env` only to check that three names are present and non-blank. They keep no value in a variable that is printed, passed as an argument or written to a file. The key reaches the service only inside `smoke.*`, as a request header, exactly as today.
- The database password is not used by the release at all: the backup runs inside the `db` container, which already has it in its own environment (`POSTGRES_USER`, `POSTGRES_PASSWORD`). The dump command reads `$POSTGRES_USER` inside the container with `sh -c`.
- The scripts never print a response body. The health step prints the status code and the `status` word only. A failure line names the step and points to `docker compose logs app`, never to a body.
- `.env.example` and the README keep placeholders (`change-me...`). A test enforces it (section 6).

## 3. The backup (NFR5.9, NFR7.22)

1. **Is there data?** Find the Compose project name (`docker compose config --format json`, field `name`) and look for a volume with the labels `com.docker.compose.project=<name>` and `com.docker.compose.volume=pgdata` (`docker volume ls -q --filter label=...`). The prefixed volume name is not hard-coded (diary follow-up 1). No such volume means a first deploy: print `release: backup skipped - no database volume yet (first deploy)` and go on. This is the only skip.
2. **Is the database up?** If the volume exists and the `db` container is not running, run `docker compose up -d db` and wait, up to 120 seconds, for its health check to report healthy; failing that, the step fails. A stopped stack is therefore backed up, never skipped.
3. **Dump inside the container.** `docker compose exec -T db sh -c 'pg_dump -U "$POSTGRES_USER" -Fc -f /tmp/<file> docassistant'`, with `<file>` = `docassistant-<UTC yyyyMMddTHHmmssZ>-v<version>.dump`.
4. **Check inside the container.** `docker compose exec -T db pg_restore --list /tmp/<file>` must exit `0` and print at least one line. The host has no PostgreSQL client, so it runs here.
5. **Copy out.** `docker compose cp db:/tmp/<file> backups/<file>` (the folder is created if missing). A file copy, so PowerShell 5.1 never touches the bytes, and no redirect of `pg_dump` output appears in any script (NFR5.9 test).
6. **Check on the host.** The copied file exists and has a size above zero. Then remove the temporary file in the container. Print `release: backup written backups/<file> (<bytes> bytes)`.

Any failure in 2 to 6 fails the step before the deploy. Backups are never deleted by the scripts. `backups/` is added to `.gitignore` and `.dockerignore`; the README says a backup holds document text (NFR7.22).

**Restore (README, not a script).** `docker compose stop app`; copy the chosen dump into the container with `docker compose cp`; `docker compose exec -T db sh -c 'pg_restore -U "$POSTGRES_USER" -d docassistant --clean --if-exists /tmp/<file>'`; then `APP_VERSION=<previous> docker compose up -d`, then the smoke script. Stopping the app first closes the window in which uploads made after the dump would be overwritten. The first release has no earlier image to roll back to (follow-up 3), and the README says so.

## 4. The published port and the compose file (NFR7.24)

The release does not edit `docker-compose.yml`. The service line stays `127.0.0.1:8080:8080` and `db` publishes no port. A root-build test parses the file's `ports` entries (section 6), so a change that would expose the stack fails `mvnw verify` rather than being found by a review.

## 5. The smoke script change (NFR7.26)

`smoke.ps1` and `smoke.sh` currently delete the sample at the end even when the upload answered `409` and the script reused the existing document, which may be the owner's own copy. The change: remember whether this run's upload was accepted (`202`); delete only then. On a reused document, print `smoke: the sample was already in the library; left in place` and still pass. The step 4 check and all other behaviour are unchanged. A test (section 6) confirms the delete follows only the accepted-upload branch. This also keeps `verify-unit.ps1`, which calls the same script, from deleting an existing sample.

## 6. Tests that stop drift (NFR9.4, NFR10.3, NFR11.4)

Plain JUnit 5 text tests in the root build, package `dev.docassistant.release` under `src/test`. They read project files from the repository root and use no Spring context, no Docker and no network. Each class covers a happy path and at least two failure cases built from fixture strings, so the tests are shown to fail on bad input.

| Class | Checks |
|---|---|
| `ReleaseScriptShapeTest` | Both scripts have the same ordered step banners (`preconditions`, `verify`, `backup`, `deploy`, `ready`, `smoke`) and the same messages for the fixed lines (NFR10.3). Each external command is followed by a status check. The step order is verify, then backup, then deploy (NFR12.24). The version pattern, the existing-image check and the three `.env` names are present and ordered before step 1 (NFR12.25). The readiness loop has a deadline (NFR12.26). The dump is copied with `docker compose cp` and no `>` redirect follows `pg_dump` (NFR5.9). The volume lookup uses labels, not the bare name `pgdata` as a volume name (follow-up 1) |
| `ReleaseSafetyTest` | No script contains `down -v`, `--volumes`, `volume rm`, `volume prune`, `system prune`, `image prune` or `rmi` (NFR5.10). No `echo`, `Write-Host` or `Write-Output` of a variable holding the key or password; no key in an argument list (NFR7.23). No `http` address other than the `BaseUrl` default, and no `curl`, `wget`, `Invoke-WebRequest` or `Invoke-RestMethod` to a host that is not `BaseUrl` (NFR2.9). Neither smoke script deletes a document unless the accepted-upload branch ran (NFR7.26) |
| `ReleaseConfigTest` | Every `ports` entry in `docker-compose.yml` begins with `127.0.0.1:` and `db` has none (NFR7.24). `backups/` is in `.gitignore` and `.dockerignore` (NFR7.22). `.env.example` has a placeholder on every `KEY`, `PASSWORD` and `SECRET` line, and the README the same (NFR7.25). Every environment name the service reads (the `${NAME...}` placeholders in `src/main/resources/application*.yml` and in `docker-compose.yml`) appears in `.env.example` as `NAME=` or as a commented `# NAME=` (FR7.1, NFR9.4) |
| `ReadmeTest` | The README exists and has the headings setup, API, evaluation, release, rollback, moving to a shared host, re-embedding and architecture decisions. Every file in `docs/adr/` is linked from it and each link resolves. The re-embedding section names the embedding model change and links ADR-0001 (NFR11.4) |

These add tests to the root build; the existing 505 stay unchanged and green. The scripts' real behaviour is proven by one live release in Code Generation Step 12 (a release of a throwaway version, a deliberate bad-version run that exits `2`, and a repeat of the same version that is refused with exit `2`), recorded in the code summary.

## 7. README plan (NFR11.3, NFR11.4)

Headings: What it is; Requirements; Setup (LM Studio models and the Developer-tab settings from `.env.example`, `.env`, first start); Using the API (Swagger UI, the key header, an example upload and question); Evaluation (what it measures, the command, reading the report, when to run it); Release (the command, what each step does, the tag the owner runs, the backup folder); Rollback (previous image tag, restore with the app stopped, smoke check); Moving to a shared host (only `.env` and the port line; the allow-list setting); Re-embedding (changing the embedding model or its dimension means re-embedding every document; ADR-0001); Architecture decisions (an index of every ADR, one line each). The README links the files; it does not repeat them. It uses placeholders only and no real host name.

## 8. Settled follow-ups and carried points

| From | Item | Settled in |
|---|---|---|
| NFR Requirements diary 1 | Volume lookup by Compose label, not a bare name | Section 3, step 1 |
| NFR Requirements diary 2 | Existing-image check in the precondition order | Section 1, step 0 |
| NFR Requirements diary 3 | The first release has no rollback image | Section 3 (restore) and the README plan |
| NFR7.26 | Smoke deletes only what it uploaded | Section 5 |
| Not decided here | The `.gitignore` and `.dockerignore` additions, the version of the README text and the ADR index entry for this Unit's decisions are made in Code Generation | Code Generation plan |
