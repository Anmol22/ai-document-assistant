# Logical Components: u3-ingestion-lifecycle

Sources: `construction/u3-ingestion-lifecycle/nfr-requirements/` (all six), `construction/u3-ingestion-lifecycle/functional-design/functional-spec.md`, `inception/contract-design/contract-summary.md` (C1–C5), `inception/domain-design/components.md`, and this stage's design files.

## Component inventory

Everything stays in the one service. u3 adds no deployable, container or library.

| Component (package) | u3 change | NFR patterns applied | Failure domain |
|---|---|---|---|
| **DocumentController** (`documents`) | Adds `GET /documents` and `DELETE /documents/{id}` (`204`) | API key on every data endpoint | Per request |
| **DocumentLibrary** (`documents`) | `accept` follows performance-design §1 (signature, hash, insert, move, enqueue). Adds `list`, `delete`, `markFailed`, `completeReady` | Insert-and-map-23505; row lock for ready and delete | Shared: PostgreSQL |
| **UploadStore** (`documents`, new) | `pathFor(UUID)`, `moveIn(MultipartFile, UUID)`, `open(UUID)`, `delete(UUID)`, `sweep()` | Server-generated paths only; idempotent delete | Container disk |
| **IngestionQueue** (`ingestion`, new) | `LinkedBlockingQueue<UUID>`, `concurrency` workers, the outer frame and the extraction watchdog | Bounded memory; every run ends; watchdog | One document at a time |
| **StartupRecovery** (`ingestion`, new) | `SmartLifecycle` run before the web server and the workers | Fail stale work, sweep disk | Startup |
| **Ingestion** (`ingestion`) | `process(Path pdf, String fileName, BooleanSupplier stillWanted)` batches embeddings itself and returns `Ready`, `Failed` or `Cancelled` | Cancellation between pages and batches | Per document |
| **PdfPageExtractor** (`ingestion`) | Reads a `FileSystemResource`. Page, character and time limits via the `toDocument` hook | Hostile-input limits | Per document |
| **ModelGateway** (`gateway`) | `embed(List<String>, RetryProfile)` with `INGESTION` and `QUERY` | Profile-based retries | Shared: LM Studio and the GPU |
| **ProblemHandler** (`common`) | Maps `MaxUploadSizeExceededException` to `413 FILE_TOO_LARGE`, the unique violation to `409`, and `UNSUPPORTED_MEDIA_TYPE` to `415` | Stable error codes | Per request |

## Interfaces changed (additive contract changes C3, C5)

```text
ingestion: IngestionResult process(Path pdf, String fileName, BooleanSupplier stillWanted)
           sealed IngestionResult = Ready(pages, chunks) | Failed(reason) | Cancelled
gateway:   List<float[]> embed(List<String> texts, RetryProfile profile)
           enum RetryProfile { INGESTION, QUERY }
documents: Page<DocumentView> list()
           void delete(UUID id)      // 404 when missing; 204 otherwise, whatever the status
extract:   Extraction extract(Path pdf, ExtractionLimits limits, BooleanSupplier stillWanted)
           record ExtractionLimits(int maxPages, long maxChars, Duration timeout)
```

`embedQuery` (u2) keeps its signature and uses `QUERY` inside the gateway.

## Configuration added (`IngestionProperties`)

| Setting | Default | Validation |
|---|---|---|
| `ingestion.max-upload-size` | 50MB | > 0. Drives the multipart limits |
| `ingestion.upload-temp-dir` | `${java.io.tmpdir}/docassistant-uploads` | Writable at startup |
| `ingestion.concurrency` | 1 | 1..4 |
| `ingestion.embed-batch-size` | 32 | 1..256 |
| `ingestion.max-pages` | 2000 | > 0 |
| `ingestion.max-extracted-chars` | 20000000 | > 0 |
| `ingestion.extraction-timeout` | 5m | > 0 |

All of them are documented in `.env.example` (u6) with their environment variable names.

## Migration `V2`

- The partial unique index on `documents(content_hash)` for active statuses.
- An index on `documents(uploaded_at)` for the list.
- A nullable `chunk_count int` column (V1 has none), filled by the ready transaction. Ready time is the existing `updated_at`.

## ADR

`docs/adr/0006-pdf-extraction-limits.md`: the three limits, the per-page hook, the watchdog, the abandoned-thread residual risk, why the mixed memory budget was dropped, and the future-work note on honouring `Retry-After` if 429 is ever retried.

## Failure domains and blast radius

| Failure | Blast radius | Containment |
|---|---|---|
| Hostile PDF | Its own document, plus up to 5 min of queue delay | Limits and watchdog. The next document continues |
| LM Studio down during ingestion | Documents being processed fail `EMBEDDING_UNAVAILABLE` | Retries, then failure. The queue continues |
| Restart mid-ingestion | Pending and processing documents | Fail `INTERRUPTED`, files swept, re-upload allowed |
| Disk full | The upload being saved | `500`, row removed |
| PostgreSQL down | Everything | `500`. A run that can't write its status is failed at the next startup |
