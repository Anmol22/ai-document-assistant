# Code Generation Plan: u6-release-docs

## Summary

- Builds: the release and the documents.
  - **A release script** (`scripts/release.ps1` and `scripts/release.sh`) in seven steps: preconditions, verify, build, backup, deploy, ready, smoke. It stops at the first failure and exits `0`, `1` (a step failed) or `2` (could not start).
  - **A backup helper** run inside the database container, so the dump and its check need no PostgreSQL client and no password on the host.
  - **Smoke script fixes**: the API key no longer goes on a `curl` command line, and the smoke run deletes only a sample it uploaded itself.
  - **Four root-build text tests** that stop the release files from drifting.
  - **`.env.example`** completed (every setting the service reads), **`README.md`**, and **`docs/adr/0009-release-and-rollback.md`**.
- Touches: `scripts/release.ps1`, `scripts/release.sh`, `scripts/release-db.sh` (new); `scripts/smoke.ps1`, `scripts/smoke.sh` (fixed); `.dockerignore`, `.env.example`, `.gitignore` (one line each, see below); `README.md`, `docs/adr/0009-release-and-rollback.md` (new); `src/test/java/dev/docassistant/release/**` (new tests). No service code, no `pom.xml`, no `Dockerfile`, no `docker-compose.yml` change.
- Tests: about 40 plain JUnit text tests in the root build (no Spring, no Docker, no network). The 505 existing tests stay unchanged. The scripts themselves are proven by a real release at the end.

Inputs:
- `construction/u6-release-docs/nfr-requirements/` (`security-requirements.md`, `tech-stack-decisions.md`), `nfr-design/security-design.md`, `infrastructure-design/` (`infrastructure-specification.md`, `monitoring-design.md`, `cicd-pipeline.md`) and the three stages' diaries.
- `inception/contract-design/contract-summary.md`, `inception/units-generation/unit-of-work.md` (U6), `inception/requirements-analysis/requirements.md` (FR7.1, FR10.1 to FR10.3, NFR2, NFR5, NFR7 to NFR12).
- Stories US5.4 (release script and smoke) and US5.5 (README and moving hosts).

**Testing order (team Testing Contract, custom).** Test-first applies to citation and page-mapping logic, which this Unit does not contain, so every layer here is implemented first and then tested. The tests are text checks of the release files; the real proof of behaviour is the live release in Step 9.

**Review notes carried into this plan.** Each design review ended READY with follow-ups; they land here:

| From | Finding | Resolved in |
|---|---|---|
| NFR requirements | Volume lookup by Compose label, not a bare `pgdata`; existing-image check in the precondition order; first release has no rollback image | Steps 3, 6, 7 |
| NFR design, Major | The smoke scripts put the API key on a `curl` command line (NFR7.23) | Step 2: headers through a temporary `curl --config` file |
| NFR design, Major | A write could land between the dump and the deploy | Steps 3 and 4: build first, stop `app`, dump, then `up -d --no-build` |
| NFR design, Minors | PowerShell 5.1 and Git Bash pitfalls; `curl.exe` for health; `APP_VERSION` PowerShell form; smoke cleanup on failure; crash-loop detection; concrete test patterns; step numbering 1 to 7 | Steps 2, 3, 4, 6, 7 |
| Infrastructure design, Major | LM Studio is not checked before `app` is stopped | Step 3: precondition check of the running app's health |
| Infrastructure design, Major | No recovery path after a failure at step 5, 6 or 7 | Step 3 (`-AllowRebuild` for any version) and Step 7 (README section "If a release fails after the deploy") |
| Infrastructure design, Minors | Word-boundary scan; counted status-check rule; `docker image ls -q`; JSON from `compose ps`; ASCII curl config; `up -d db`; `up -d --no-build`; repository root; dirty-tree warning; `stop -t 30` | Steps 3, 4, 6 |

**Decisions in this plan that the owner can veto:**
- **The live release in Step 9 is real.** It releases version `0.1.0` with `-AllowRebuild` (the tag development builds already used) against your running stack: it takes a backup of your current database into `backups/`, briefly stops `app` while it dumps and restarts it, and ends with the smoke check. It tags nothing in git. Say at approval if you would rather skip the live release and only run the failure drills.
- **`.gitignore` gains one line (`backups/`).** It is your file, and the work cannot keep backups out of the repository without it (NFR7.22). Nothing else in it changes.
- **`-AllowRebuild` works for any version**, not only `0.1.0` (the infrastructure review's recovery finding). The script announces that the earlier image of that version is replaced.
- **Steps are numbered 1 to 7** (the design file's six-step table is superseded by `infrastructure-specification.md`).

## Steps

- [ ] **Step 1: Runner readiness and the helper file** (NFR9.4)
  - Create `src/test/java/dev/docassistant/release/` with a small `ProjectFiles` helper that reads project files as text from the repository root (a path relative to the working directory, failing with a clear message when a file is missing).
  - Create `scripts/release-db.sh`: the backup helper run inside the `db` container with `sh /tmp/release-db.sh <file>`. It runs `pg_dump -U "$POSTGRES_USER" -Fc -f /tmp/<file> docassistant`, then `pg_restore --list /tmp/<file>`, and exits non-zero unless both pass and the listing has at least one line. It prints nothing but the line count.
  - Runner command, recorded in `unit-test-instructions.md`: `.\mvnw.cmd -q test "-Dtest=Release*Test,ReadmeTest"`.

- [ ] **Step 2: Fix the smoke scripts** (NFR7.23, NFR7.26)
  - `scripts/smoke.ps1` and `scripts/smoke.sh`: write the key header into a temporary curl config file (ASCII, with `\` and `"` escaped, `-F file=@path` stays on the command line), pass it with `--config`, and delete it in `finally` (PowerShell) or a `trap` (shell). No `-H "X-API-Key: ..."` remains on any command line.
  - Remember whether this run's upload answered `202`. Delete the sample at the end, and in the `finally`/`trap` on any failure after the upload, only when it did. On a reused document (`409`) print `smoke: the sample was already in the library; left in place` and still pass.
  - Re-run `scripts/smoke.ps1` against the running stack once to show it still passes (it uploads, asks, deletes).

- [ ] **Step 3: The PowerShell release script** (NFR2.9, NFR5.9 to NFR5.11, NFR7.23, NFR8.24, NFR12.24 to NFR12.26; `infrastructure-specification.md`; every follow-up in the table above)
  - `scripts/release.ps1 -Version <x.y.z> [-BaseUrl <url>] [-AllowRebuild]`. Changes to the repository root first. `$ErrorActionPreference = 'Stop'`, with no stderr redirection on native commands; each native command's exit code is checked. One `Fail` function prints `release: FAILED - step <n> <name>: <reason>` and exits `1`; precondition failures exit `2`. Every line starts with `release:` and prints no body, key or password. Banners are `release: [N/7] <name>`.
  - Step 1 `preconditions`: version `^\d+\.\d+\.\d+$`; `.env` has non-blank `API_KEY`, `DB_USER`, `DB_PASSWORD` (names only in messages); `docker info`; when `app` is running, `GET /actuator/health` (with `curl.exe`) must show `lmStudio` up, otherwise exit `2` naming the component; `docker image ls -q doc-assistant:<version>` empty unless `-AllowRebuild`, which prints the replacement warning. A warning (not a failure) when `git status --porcelain` shows uncommitted changes in a repository that has commits.
  - Step 2 `verify`: root `mvnw.cmd verify`, then `mvnw.cmd -f evaluation/pom.xml verify`.
  - Step 3 `build`: `docker compose build app` with `APP_VERSION` set in the script process only and restored afterwards.
  - Step 4 `backup`: find the project name (`docker compose config --format json`, `ConvertFrom-Json`) and the volume by labels (`docker volume ls -q --filter label=com.docker.compose.project=<name> --filter label=com.docker.compose.volume=pgdata`); none means a first deploy, print the skip line. Otherwise `docker compose stop -t 30 app` (when it exists), `docker compose up -d db` and a bounded wait for healthy, `docker compose cp scripts/release-db.sh db:/tmp/release-db.sh`, `docker compose exec -T db sh /tmp/release-db.sh <file>`, `docker compose cp db:/tmp/<file> backups/<file>`, check the host file is non-empty, remove the temporary files in the container. On any failure after the stop, run `docker compose start app` once, say so, and fail.
  - Step 5 `deploy`: record the previous image of `app` (or `none`), then `docker compose up -d --no-build` with `APP_VERSION` set for the call.
  - Step 6 `ready`: poll `curl.exe -s -o <temp> -w %{http_code}` of `/actuator/health` every 2 s for up to 120 s; `200` and `status` `UP` is ready; a `DEGRADED` or `DOWN` report prints the component names that are not up; an `app` container that is not running, or `restarting` for more than 20 s, fails at once with a pointer to `docker compose logs app`.
  - Step 7 `smoke`: run `scripts/smoke.ps1 -BaseUrl <url>`.
  - End: append a line to `backups/release-history.log` (also on failure, with the failing step), print `release: PASSED - <version>`, the rollback line, the git tag command (never run) and the reminder to run `scripts/evaluate.ps1`.

- [ ] **Step 4: The shell twin** (NFR10.3)
  - `scripts/release.sh <version> [--base-url <url>] [--allow-rebuild]` with the same steps, banners, messages and exit codes. `set -eu`, `MSYS_NO_PATHCONV=1`, the project name from `COMPOSE_PROJECT_NAME` or the lower-cased folder name reduced to letters, digits, `-` and `_`. Its executable bit is set with `chmod`, as for the other scripts (not recorded anywhere while the folder is not a git repository with commits; stated in the code summary).
  - Not executed in this environment unless a POSIX shell is available (Git Bash is); if it runs, run its precondition drills only (bad version, repeated version).

- [ ] **Step 5: Configuration files** (NFR7.22, NFR7.25, NFR9.4, FR7.1)
  - `.dockerignore`: add `backups/`. `.gitignore`: add `backups/`.
  - `.env.example`: add every environment name the service or `docker-compose.yml` reads that is missing (found by Step 6's `ReleaseConfigTest`, run once before this edit to list them), each with a comment, a placeholder or the default, and the owning Unit. Document `APP_VERSION` as the version a plain `docker compose up` uses, with the PowerShell and POSIX forms of overriding it.

- [ ] **Step 6: The drift tests** (NFR2.9, NFR5.9, NFR5.10, NFR7.22 to NFR7.26, NFR9.4, NFR10.3, NFR11.4, NFR12.24 to NFR12.26)
  - `ReleaseScriptShapeTest`: the `release: [N/7] <name>` banners match in both scripts and in the same order (preconditions, verify, build, backup, deploy, ready, smoke) with the same fixed messages; each native call (`docker`, `mvnw`, `curl`) has a status test within 3 lines or sits in an `if`/`||` form; the step order is verify before build before backup before deploy; the version pattern, the image check and the three `.env` names appear before step 2; the readiness loop has a deadline; the dump is copied with `docker compose cp` and no `>` redirect follows `pg_dump`; the volume lookup uses the two labels.
  - `ReleaseSafetyTest`: word-boundary scan (`\bdown\s+-v\b`, `--volumes`, `\bvolume\s+(rm|prune)\b`, `\b(system|image)\s+prune\b`, `\brmi\b`) over `release.ps1`, `release.sh`, `release-db.sh`, `smoke.*`; no key or password variable on a line with `Write-Host`, `Write-Output`, `echo` or `printf`, and none inside a native command's argument list; no `X-API-Key:` literal inside a `curl` argument line in a smoke script; no `http` address except the `BaseUrl` default; every delete call in a smoke script is guarded by the accepted-upload flag.
  - `ReleaseConfigTest`: every `ports` entry in `docker-compose.yml` starts `127.0.0.1:` and `db` has none; `backups/` is in `.gitignore` and `.dockerignore`; every `KEY`, `PASSWORD`, `SECRET` line in `.env.example` has a `change-me` value; every `${NAME` in `application*.yml` and `docker-compose.yml` appears in `.env.example` as `NAME=` or `# NAME=`.
  - `ReadmeTest`: the headings listed in Step 7 exist; every file in `docs/adr/` is linked and each link resolves; the README names ADR-0001 in the re-embedding section; no non-placeholder value on a key or password line.
  - Each class has a happy path and at least two failure cases built from broken fixture text, to show the check can fail. The committed files are the happy path.

- [ ] **Step 7: README** (FR10.3, NFR11.3, NFR11.4; US5.5)
  - `README.md` with the headings: What it is; Requirements; Setup; Using the API; Evaluation; Release; Rollback; If a release fails after the deploy; Moving to a shared host; Re-embedding; Architecture decisions. Content as in `security-design.md` section 7 and the infrastructure review follow-ups (first release has no rollback image; the short downtime; the backup holds document text; pruning backups). Placeholders only.
  - The ADR index lists every file in `docs/adr/` (0001 to 0009) with one line each.

- [ ] **Step 8: ADR** (ADR-005 and the Deployment practice)
  - `docs/adr/0009-release-and-rollback.md`: the seven-step release and why the build comes before the backup; backup inside the container and copied with `compose cp`; the refused existing image and `-AllowRebuild`; the script never tags or pushes; rollback is documented, not automated; text tests as the gate. Alternatives rejected as in `tech-stack-decisions.md`.

- [ ] **Step 9: Full verification and the live release.** In order, stopping at the first failure:
  1. `.\mvnw.cmd -q test "-Dtest=Release*Test,ReadmeTest"`, then `.\mvnw.cmd verify` at the root (Docker Desktop running): green, 505 existing tests plus the new ones, coverage floor held.
  2. `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-unit.ps1` (the recorded verification command; it runs the fixed smoke script).
  3. Failure drills against the real script: a malformed version (exit `2`, nothing changed); then, after the live release, a repeated version without `-AllowRebuild` (refused, exit `2`).
  4. The live release: `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/release.ps1 -Version 0.1.0 -AllowRebuild`. Record the output, the dump's `pg_restore --list` line count, the new `backups/release-history.log` line, and that `git status` does not list `backups/`. A failure is a defect in this Unit and is fixed, never worked around.
  5. Write `code-summary.md` (including the Step 4 note on `release.sh`), `source-manifest.json` and `traceability.json` (`aidlc engine sensor-traceability --stage code-generation --unit u6-release-docs --write-upstream`, then add the rows the unit carries by hand).

## Testing Contract

```json
{
  "version": 1,
  "methodology": "custom",
  "source": "team",
  "ordering": "Tests are written before implementation for the citation and page-mapping logic; for every other layer, implement the layer, then write and run its tests.",
  "scope": "mvp",
  "test_strategy": "standard",
  "project_type": "greenfield",
  "applicable_notes": [
    {
      "layer": "org",
      "text": "We treat tests as a first-class deliverable in every Bolt. The specific\nmethodology (TDD, BDD, ATDD, or classic test-after) is affirmed at\npractices-discovery and recorded in `team.md` under this heading with explicit\n`Methodology` and `Ordering` fields; Code Generation resolves those fields\nindependently from coverage, tooling, and scope notes.\n\nWhen no posture has been affirmed, our default per scope is:\n- **Methodology**: test-after\n- **Ordering**: implement each applicable testable layer, then write and run\n  that layer's tests.\n- `mvp`, `enterprise`, `feature`, `infra` add an 80% line-coverage\n  floor and CI execution before merge.\n- `bugfix`, `security-patch` add a targeted regression for the specific\n  bug/vulnerability and require the existing suite to remain green.\n- `express` uses the Minimal strategy: requirement-driven unit tests (one per\n  requirement, with a happy-path floor per component); existing tests remain\n  green.\n- `poc`, `refactor`, `workshop`, `classic` add no extra new-test floor and require the\n  existing suite to remain green.\n\nThe active `Test Strategy` still applies in every scope and determines test\nvolume/types. Scope floors are additive; they never reduce or replace the\nselected strategy.\n\nBuild and Test verifies defined coverage floors and affirmed quality targets;\nthey may not be weakened to make a step pass.\n\nAffirm a stricter posture in `team.md` if the team commits to one."
    },
    {
      "layer": "team",
      "text": "Tests are part of every Bolt, not a separate step at the end.\n\n- **Methodology**: custom\n- **Ordering**: Tests are written before implementation for the citation and page-mapping logic; for every other layer, implement the layer, then write and run its tests.\n- **Methodology evidence**: the owner chose test-first for citation and page mapping because tests written straight after the agent's own code tend to approve whatever the code does, bugs included. Citation correctness is the product's core promise, so its expected behaviour is pinned down before the code exists. Elsewhere, test-after keeps the pace up.\n- **Build tool**: Maven with the Maven Wrapper committed (`mvnw` / `mvnw.cmd`), so the build runs without a separate Maven install.\n- **Unit tests**: JUnit 5, Mockito and AssertJ. LM Studio is replaced by fakes in unit tests (test doubles of the chat and embedding models, or a stubbed HTTP server), so unit tests never need LM Studio running.\n- **Integration tests**: Testcontainers with the `pgvector/pgvector` PostgreSQL image for the repository and vector-search layer. They need Docker Desktop running and nothing else.\n- **Coverage floor**: JaCoCo enforces an 80% line-coverage floor in the build, so falling below it fails `mvnw verify`. Any exclusion (for example the Spring Boot main class) is listed in the POM.\n- **Verify command**: `mvnw.cmd verify` on Windows (`./mvnw verify` elsewhere) runs the formatting check, compile, unit tests, integration tests and the coverage check. With no CI server, this local build stands in for \"CI execution before merge\".\n- **Evaluation set** (backlog IB-07): the roughly 20 answerable and 5 unanswerable questions run against the live stack and live LM Studio. It is a separate command, not part of the verify command and not a coverage gate, because its result depends on the loaded model. We run it before tagging a release and after any model or prompt change.\n- **Test data**: only public sample PDFs are committed. Confidential documents never enter the repository or the test suite.\n- Every test covers the happy path and at least two error or edge cases. Tests that pass regardless of the implementation are not accepted."
    }
  ],
  "obligations": {
    "strategy": "standard",
    "strategy_volume": [
      "Five to eight tests per component.",
      "Unit tests plus integration tests for key boundaries.",
      "Add E2E, performance, or security tests when requirements demand them."
    ],
    "scope_floor": [
      "Meet an 80% line-coverage floor.",
      "Run the selected tests in CI before merge."
    ],
    "combination_rule": "Apply every selected-strategy obligation and every scope-floor obligation; neither replaces the other, and a targeted scope regression may add the narrowest necessary test type beyond the strategy default."
  },
  "plan_profile": {
    "methodology": "custom",
    "runner_step": "Bootstrap the minimal test runner/configuration and record the exact unit-scoped command.",
    "runner_ready_before_first_test": true,
    "testable_layers": [
      "Data model / database behavior",
      "Repository / data access",
      "Business logic",
      "API / endpoint",
      "Frontend behavior"
    ],
    "steps": [
      "Project structure and production configuration skeleton.",
      "Bootstrap the minimal test runner/configuration and record the exact unit-scoped command.",
      "Custom ordering - Tests are written before implementation for the citation and page-mapping logic; for every other layer, implement the layer, then write and run its tests.",
      "Implementation and tests - preserve that exact ordering; do not convert it to layer-local TDD.",
      "Environment/build configuration.",
      "Documentation and traceability."
    ]
  },
  "input_sha256": "sha256:3e7206aea59768ea9f64ff1fe67a339e81f4ba696c601a4a0816ea80b90d1c22",
  "contract_sha256": "sha256:101ce2fce3dca8f9e0ff968aaf00457a8024706f7913bba996c8296ac14eaf01"
}
```
