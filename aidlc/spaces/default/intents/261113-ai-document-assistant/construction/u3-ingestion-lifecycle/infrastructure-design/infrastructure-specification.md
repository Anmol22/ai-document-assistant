# Infrastructure Specification: u3-ingestion-lifecycle

Sources: `construction/u3-ingestion-lifecycle/nfr-design/` (performance-design §1 and §3, security-design §3–§5, reliability-design §3, §4 and §6, scalability-design §1–§2, logical-components), `construction/u3-ingestion-lifecycle/nfr-design/reviews/review-01.md`, `construction/u3-ingestion-lifecycle/functional-design/functional-spec.md`, `inception/contract-design/contract-summary.md` (C4), `inception/domain-design/components.md`, and the committed `docker-compose.yml` and `Dockerfile` (u1).

u3 adds no service, container, volume, port or cloud resource. The stack stays as it is: Docker Compose on the owner's laptop with `app` and `db`, and LM Studio on the host. The changes are container settings, one migration and new configuration keys.

## 1. App container memory (NFR6.7; review Major 2)

| Item | Today (u1) | u3 |
|---|---|---|
| Compose memory limit for `app` | None (Docker Desktop's VM limit applies) | `mem_limit: 1536m` |
| Heap | `-XX:MaxRAMPercentage=75` in the `ENTRYPOINT` | Unchanged: about 1,150 MB under the new limit |

The heap budget at `ingestion.concurrency: 1`:

| Consumer | Estimate |
|---|---|
| Spring Boot, Hikari, the HTTP client and question traffic | about 250 MB |
| One worker extracting (performance-design §3) | about 300 MB |
| One abandoned extraction thread still holding its PDF (reliability-design §3) | about 300 MB |
| Headroom | about 300 MB |

- **Abandoned threads.** At most one may be alive (carried into Code Generation as a requirement on `IngestionQueue`). While one is alive, the worker doesn't start the next extraction. The document waits as `pending`. The worker resumes when the abandoned thread exits. If it is still alive after a further `extraction-timeout`, the worker logs `ingestion.extraction.stuck` and the health endpoint (u4) reports ingestion as degraded. A restart clears it.
- **Concurrency.** The figures above support `concurrency: 1`, the default and the only value used on one GPU. Each extra worker needs about 600 MB more (one active extraction plus one abandoned slot). The startup check therefore limits `ingestion.concurrency` to `1..2` rather than `1..4`, and `.env.example` and the README say that `2` needs `mem_limit` raised to about 2.2 GB.
- Docker Desktop's own VM memory must be at least 4 GB (PostgreSQL plus the app plus headroom). The README states this in its prerequisites.

## 2. Temporary upload storage (NFR2.5, NFR6.10)

- **Location:** `ingestion.upload-temp-dir` defaults to `${java.io.tmpdir}/docassistant-uploads`, which is `/tmp/docassistant-uploads` in the container. It is in the container's writable layer, **not** a volume and not a bind mount, so uploaded bytes never reach the host file system and disappear when the container is recreated.
- **Spool:** `spring.servlet.multipart.location: ${ingestion.upload-temp-dir}/multipart` with `file-size-threshold: 0` is set in `application.yml`, so the framework spool and the queued files share one file system and `transferTo` is a rename (performance-design §1).
- **Ownership:** the container runs as UID 10001. `/tmp` is writable by that user in the `eclipse-temurin:21-jre` image, and `StartupRecovery` creates both directories with mode `700`.
- **Space:** peak use is (queued documents + in-flight uploads) × 50 MB (scalability-design §2). The writable layer lives in Docker Desktop's virtual disk, which is far larger than that.
- **Restart behaviour:** `docker compose restart app` keeps the writable layer, so the startup sweep (reliability-design §4) removes the leftovers. `docker compose up -d --build` recreates the container, which removes them anyway.

## 3. Upload limits through the stack

There is no reverse proxy, so the service's own multipart limits are the only ones (security-design §4): `max-file-size` = `INGESTION_MAX_UPLOAD_SIZE` (default 50MB) and `max-request-size` = that + 1 MB. Tomcat's `server.tomcat.max-swallow-size` stays at its default. A refused body is answered `413` by the service.

## 4. Database migration `V2`

- `V2__active_content_hash_unique.sql` (forward-only, NFR5.3): the partial unique index on `documents(content_hash)` for active statuses, an index on `documents(uploaded_at)`, and the nullable `chunk_count int` column.
- Flyway applies it at app startup against the `db` service, as with `V1`. The release script's `pg_dump` runs before the deploy (team Deployment practice), so the pre-`V2` schema can be restored.
- **Precondition.** If the existing data holds two active documents with the same hash, `V2` fails and the app doesn't start (reliability-design §6). The README gives the query that finds them.

## 5. Configuration keys added

All of them are in `.env.example` (u6) with placeholders that equal the defaults, and none is a secret:

| Environment variable | Property | Default |
|---|---|---|
| `INGESTION_MAX_UPLOAD_SIZE` | `ingestion.max-upload-size` | `50MB` |
| `INGESTION_UPLOAD_TEMP_DIR` | `ingestion.upload-temp-dir` | `${java.io.tmpdir}/docassistant-uploads` |
| `INGESTION_CONCURRENCY` | `ingestion.concurrency` | `1` (range 1..2) |
| `INGESTION_EMBED_BATCH_SIZE` | `ingestion.embed-batch-size` | `32` |
| `INGESTION_MAX_PAGES` | `ingestion.max-pages` | `2000` |
| `INGESTION_MAX_EXTRACTED_CHARS` | `ingestion.max-extracted-chars` | `20000000` |
| `INGESTION_EXTRACTION_TIMEOUT` | `ingestion.extraction-timeout` | `5m` |

## 6. Environments

There is still one environment: the laptop. Integration tests use Testcontainers with the same `pgvector/pgvector` image. They set `upload-temp-dir` to a JUnit temporary directory and the extraction limits low.
