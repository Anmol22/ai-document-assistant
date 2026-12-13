# Delivery Pipeline: u1-skeleton

Inputs: team Deployment and Testing Posture practices, the recorded Construction Verification Command, `infrastructure-specification.md`, `monitoring-design.md`, and `construction/u1-skeleton/nfr-design/` (security- and reliability-design.md). There is no CI server: the local build stands in for CI (team practice).

## Stages and gates

| # | Stage | Command | Gate (stop on failure) |
|---|---|---|---|
| 1 | Verify | `mvnw.cmd verify` | Spotless check, compile (Java 21), unit tests, Testcontainers integration tests, ArchUnit rules, and the JaCoCo 80% line floor |
| 2 | Build and start | `docker compose up -d --build` | Image builds, `db` healthy, `app` passes its startup checks |
| 3 | Smoke | `scripts/smoke.ps1` (and `scripts/smoke.sh`) | Uploads the committed sample PDF, polls until `ready` (timeout 300 s), asks a known question, and asserts a citation to the expected file and page |

**Construction Verification Command** (recorded): `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-unit.ps1` runs stages 1–3 in order and stops at the first failure with a non-zero exit code. u1 creates this script. Prerequisites: Docker Desktop running, and LM Studio running with both models loaded.

## Test automation integration

- Unit tests (Surefire) and integration tests (Failsafe with Testcontainers) both run inside `verify`. LM Studio is faked in all of them.
- Only the smoke stage talks to live LM Studio, which is the point of the walking skeleton.

## Deployment strategy

Recreate in place on the laptop: `docker compose up -d --build` replaces the `app` container, while the database volume persists. There is no blue-green deployment (single user, single host).

## Rollback

- **In the skeleton:** rebuild from the previous commit and `docker compose up -d --build`.
- **From u6 on:** the full release script adds the `pg_dump` backup before deploying and versioned image tags, so a rollback points Compose at the previous tag and restores the dump if the schema changed.

## Environment promotion

None: there is one environment. Moving to a shared host is a configuration change (a new `.env` and an allow-list entry), not a promotion pipeline.

## Secrets in the pipeline

- `.env` provides the secrets. It is never committed, never printed by the scripts, and never baked into the image.
- The image contains no configuration values. Everything arrives as environment variables at container start.
- The smoke script reads the API key from the environment and never echoes it.
