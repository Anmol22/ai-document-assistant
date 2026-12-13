# Infrastructure Specification: u6-release-docs

Sources: `construction/u6-release-docs/nfr-design/security-design.md` and its `memory.md` follow-ups, `nfr-requirements/tech-stack-decisions.md`, `inception/domain-design/components.md` (no component of this Unit: it holds no application logic), `inception/contract-design/contract-summary.md` (the health and document endpoints), the existing `docker-compose.yml`, and the team's Deployment practice.

This Unit has no `functional-spec` (Functional Design did not run for it). It adds no server, container, port, volume or network. It adds the way a new version is put onto the existing stack, one host folder for backups, and the documents that describe the stack. The stack stays two containers on the owner's laptop with LM Studio on the host.

## Deployment

| Item | Specification |
|---|---|
| Target | Docker Compose on the owner's Windows laptop (Docker Desktop). One environment; no staging (team Deployment) |
| Containers | `db` (`pgvector/pgvector:0.8.7-pg17`) and `app` (`doc-assistant:<version>`). Unchanged |
| Image tag | `doc-assistant:<MAJOR.MINOR.PATCH>`, set for one release through `APP_VERSION` in the release script's process only. The compose default (`0.1.0`) and `.env.example` stay as the "plain `docker compose up`" version (follow-up c). A version whose image exists is refused unless the owner passes the rebuild switch (NFR5.11) |
| Data | Named volume `pgdata` (Compose project prefix applies). The release never removes it (NFR5.10) |
| Backups | Host folder `backups/` in the project, git-ignored and Docker-ignored (NFR7.22). Files `docassistant-<UTC time>-v<version>.dump`. Kept until the owner deletes them. A release also appends one line to `backups/release-history.log` (time, version, previous image, backup file name, result), which holds no secret and no content |
| Published ports | `127.0.0.1:8080` for `app` only; `db` publishes none. Unchanged and test-protected (NFR7.24) |
| LM Studio | On the host, outside Docker, reached as `host.docker.internal`. Not touched by the release; the health call reports whether it is reachable |
| Resource limits | `app` keeps `mem_limit: 1536m` and the log rotation already in the compose file. No change |

## The deployment sequence (replaces the order in `security-design.md` section 1)

A reviewer finding (a write landing after the dump, during the multi-minute image build) changes the order so that nothing is written between the dump and the new version. Steps are numbered 1 to 7 everywhere, in the scripts, the tests, the README and the code summary (follow-up g). This supersedes the six-step table of the reviewed design file, which stays unedited.

| Step | Name | Does | On failure |
|---|---|---|---|
| 1 | `preconditions` | version form, `.env` names present, Docker answers, image absent (or rebuild switch) | exit `2`, nothing changed |
| 2 | `verify` | `mvnw verify`, then `mvnw -f evaluation/pom.xml verify` | exit `1`; old stack untouched |
| 3 | `build` | `docker compose build app` with `APP_VERSION=<version>`. The old `app` keeps serving while the image builds | exit `1`; old stack untouched |
| 4 | `backup` | stop `app` (if it exists), so no write follows the dump; start `db` if its volume exists and it is stopped; dump inside `db`, check, copy out (security-design section 3) | the script runs `docker compose start app` once to bring the old app back, says so, and exits `1` |
| 5 | `deploy` | `docker compose up -d` (the image is already built, so `app` is recreated from it; `db` is left alone) | exit `1`; the old image is still on disk for rollback; the README gives the commands |
| 6 | `ready` | poll `GET <BaseUrl>/actuator/health` with `curl.exe` every 2 s for up to 120 s: HTTP `200` and `status` `UP` is ready; an `app` that is not running, or that has been `restarting` for more than 20 s, fails at once with `docker compose logs app` | exit `1` |
| 7 | `smoke` | `scripts/smoke.ps1` or `smoke.sh` with the same `BaseUrl` | exit `1` |

The only downtime is from the `stop app` in step 4 to a ready `app` in step 6: the dump (seconds for this data size) plus the container start. The README says so. A release that fails after step 4 leaves the owner at a known state: the failure line says whether the old app was restarted and prints the rollback commands.

## Shared infrastructure

| Item | Specification |
|---|---|
| Release history | `backups/release-history.log`, append-only, one line per release attempt |
| Windows and shell portability | The PowerShell script is the primary one. Native commands run with stderr not redirected under `$ErrorActionPreference = 'Stop'` (PowerShell 5.1 turns redirected native stderr into errors); instead each command's exit code is checked. The `sh -c` dump and check commands live in a small script file copied into the container with `docker compose cp` (so no inner double quotes pass through PowerShell 5.1), run with `sh /tmp/<file>`. The shell twin sets `MSYS_NO_PATHCONV=1` so Git Bash does not rewrite `/tmp` paths. The project name is read from `docker compose config --format json` in PowerShell (`ConvertFrom-Json`) and, in the shell twin, from `COMPOSE_PROJECT_NAME` when set, else the lower-cased folder name with characters other than letters, digits, `-` and `_` removed, which is Compose's own rule |
| Secrets | Unchanged: `.env` (uncommitted); `.env.example` with placeholders. The smoke scripts stop passing the key on a `curl` command line (follow-up MAJOR 1): headers go through a config file the script writes to a temporary file with the key, read by `curl --config` and deleted in a `finally`/`trap` |

## Rollback

Documented in the README and printed on failure: stop `app`; if the schema changed, restore the chosen backup into `db` (`pg_restore --clean --if-exists`); start the previous image with `APP_VERSION=<previous>` (PowerShell: `$env:APP_VERSION='<previous>'; docker compose up -d`; POSIX: `APP_VERSION=<previous> docker compose up -d`); run the smoke script. The first release has no previous image (follow-up 3).

## Cost

None. No new service or storage beyond the backup files on the laptop's disk (about the size of the database each; the owner prunes).

## Not applicable

| Topic | Reason |
|---|---|
| Cloud services, IaC, VPC, IAM | The deployment target is the owner's laptop; no cloud account is used (project rule: no cloud AI) |
| Autoscaling, multiple environments, blue/green | One environment, one container per service |
| Container registry | Images are built and kept locally; no registry |
