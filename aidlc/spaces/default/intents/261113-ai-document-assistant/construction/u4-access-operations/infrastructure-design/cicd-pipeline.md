# CI/CD Pipeline: u4-access-operations

Sources: `infrastructure-specification.md` (this stage), `construction/u4-access-operations/nfr-design/security-design.md` (sections 2, 4, 5 and 8), `reliability-design.md` (sections 1 to 5), `observability-design.md` (section 2), `performance-design.md`, `scalability-design.md`, `logical-components.md`, `construction/u4-access-operations/functional-design/functional-spec.md`, `inception/contract-design/contract-summary.md` (C1, C2, C3), `inception/domain-design/components.md`, the team Deployment and Testing Posture practices in `memory/team.md`, and the u1 to u3 pipeline (`mvnw verify`, then the release script).

There is no CI server. The pipeline is still the local verify command plus the one release script. u4 changes what runs inside them, not their shape.

## Verify (`mvnw.cmd verify`)

| Step | u4 addition |
|---|---|
| Format check, compile | None. The `springdoc` dependency is added to `pom.xml`, in the release line that supports the project's Spring Boot version (pinned in the Code Generation plan) |
| Unit tests | Exemption policy cases (the five entries, method, plain-address and spelling cases from security-design section 2); request-ID validation; the 401 answer equal for every failure; the error renderer and the catch-all by class and frames; health status table, single-flight sharing and probe bounds with a fake clock; settings validation; the Compose port test |
| Integration tests (Testcontainers, `pgvector/pgvector`) | The full pipeline with a real database: `401` before the body-size limit, health with the database stopped, health with a stubbed LM Studio down, the main pool unchanged and the health pool at one connection, the NFR7.14 paths, the API description and Swagger UI served with the network blocked |
| Log-safety test | `LogSafetyIT` extended with the marker flows of observability-design section 2, at INFO and DEBUG |
| Architecture test | Unchanged rule (only `gateway` uses model clients); a new rule that the service has no asynchronous request handling (so the request ID stays on its thread) |
| Coverage floor (80% lines, JaCoCo) | Unchanged; the new code is in scope |

Tests use small stubs for LM Studio (a stub HTTP server) and for time (a fake monotonic clock), so none waits for a real timeout and none needs LM Studio running.

## Release script (u6 owns it)

| Step | u4 relevance |
|---|---|
| Verify, `pg_dump`, `docker compose up -d --build` | Unchanged |
| Smoke check | Gains one call: `GET /actuator/health` must return `200` with `UP` before the question is asked. u6 adds it to the smoke scripts; until then `scripts/smoke.ps1` and the unit's own verification command (`scripts/verify-unit.ps1`) are unchanged |

## Deployment strategy and rollback

Unchanged. A deploy replaces the `app` container with the new image tag; the previous tag stays available. u4 has no database migration, so a rollback needs no restore. A rollback that returns to a build without the request ID or health endpoint loses only those two features.

## Secrets in the pipeline

The API key stays in the uncommitted `.env`. The verify tests use a fixed test key set by the test itself, never a real one. The two new settings are not secrets and are documented in `.env.example`.
