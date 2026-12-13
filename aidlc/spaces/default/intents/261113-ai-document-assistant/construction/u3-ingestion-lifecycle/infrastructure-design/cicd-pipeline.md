# CI/CD Pipeline: u3-ingestion-lifecycle

Sources: `infrastructure-specification.md` (this stage), `construction/u3-ingestion-lifecycle/nfr-design/reliability-design.md` (§6) and `security-design.md` (§5), `inception/contract-design/contract-summary.md` (C4), the team Deployment and Testing Posture practices in `memory/team.md`, and the u1 pipeline (`mvnw verify`, then the release script).

There is no CI server. The pipeline is still the local verify command plus the one release script. u3 changes what runs inside them, not their shape.

## Verify (`mvnw.cmd verify`)

| Step | u3 addition |
|---|---|
| Format check, compile | None |
| Unit tests | Signature check, `UploadStore` paths, extraction limits over small samples, retry profiles against a stub server, the worker's outer frame |
| Integration tests (Testcontainers, `pgvector/pgvector`) | `V1`+`V2` on an empty database; the duplicate race; delete during processing; startup recovery; list; the extended `LogSafetyIT` |
| Coverage floor (80% lines, JaCoCo) | Unchanged; the new code is in scope |

- **Test samples.** Small public or generated PDFs only: a 4-page sample, an encrypted sample, a truncated file, a text-heavy sample and a multi-page image-only sample. They go under `src/test/resources/pdf/`. No confidential document enters the repository (team Testing Posture).
- **Runtime.** Limits are set low in tests (for example 3 pages, 500 characters, 200 ms), and the time limit uses a slow-page stub, so no test waits minutes.

## Release script

Order unchanged: verify, `pg_dump`, `docker compose up -d --build`, smoke check.

- **Backup before `V2`.** The `pg_dump` runs before the deploy that first applies `V2`. If `V2` fails on duplicate data, the app container exits, the smoke check fails and the script stops. The owner fixes the duplicates (README query) or rolls back to the previous image tag. The schema is unchanged in that case, because Flyway runs `V2` in one transaction.
- **Smoke check.** The existing smoke script uploads a sample, waits for `ready` and asks a question. u3 adds two steps: it lists documents and checks the sample is present, then deletes the sample at the end and checks `204`. The smoke run leaves no document behind and can be repeated without hitting `409`.
- **Upload timing (NFR1.8).** Build and Test runs a one-off measurement with a 50 MB sample generated locally (not committed) and records `document.accepted durationMs`. It is not part of the release script.

## Rollback

As in u1: point Compose at the previous image tag. Once `V2` has applied, the previous image still runs against the new schema: the extra index and the nullable column don't break u2 code. Restoring the dump is needed only to undo `V2` itself.
