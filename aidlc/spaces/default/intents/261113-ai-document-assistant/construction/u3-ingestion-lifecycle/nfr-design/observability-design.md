# Observability Design: u3-ingestion-lifecycle

Sources: `construction/u3-ingestion-lifecycle/nfr-requirements/observability-requirements.md` (NFR8.12–NFR8.15) and `security-requirements.md` (NFR8.11), `construction/u3-ingestion-lifecycle/functional-design/rules.md` (BR15.5), and this stage's reliability and security designs.

## 1. Events

All events are SLF4J key=value lines, as in u1 and u2. Every field is an ID, a number, a status, an enum constant or a duration.

| Event | Level | Fields | Logger |
|---|---|---|---|
| `document.accepted` | INFO | `documentId`, `sizeBytes`, `durationMs` | `DocumentLibrary` |
| `document.rejected` | INFO | `code`, `sizeBytes` (when known) | `DocumentLibrary` |
| `document.deleted` | INFO | `documentId`, `statusAtDeletion`, `chunksRemoved` | `DocumentLibrary` |
| `ingestion.started` | INFO | `documentId`, `queueWaitMs` | `IngestionQueue` |
| `ingestion.chunked` | INFO | `documentId`, `pages`, `chunks` (u1, unchanged) | `Ingestion` |
| `ingestion.completed` | INFO | `documentId`, `chunks`, `pages`, `durationMs` | `IngestionQueue` |
| `ingestion.failed` | WARN | `documentId`, `reason`, `limit` (only for `UNREADABLE_PDF` from a limit: `pages`, `characters`, `time`) | `IngestionQueue` |
| `ingestion.cancelled` | INFO | `documentId`, `phase` (`extracting`, `embedding`, `ready`) | `IngestionQueue` |
| `ingestion.skipped` | INFO | `documentId`, `status` | `IngestionQueue` |
| `ingestion.extraction.abandoned` | WARN | `documentId` | `IngestionQueue` |
| `ingestion.status_write_failed` | ERROR | `documentId`, `error` (class name) | `IngestionQueue` |
| `model.embed.retry` | WARN | `attempt`, `kind` (`connection`, `http_5xx`), `profile` | `ModelGateway` |
| `model.embed.failed` | WARN | `kind`, `profile`, `attempts` | `ModelGateway` |
| `recovery.interrupted` | WARN when count > 0, else INFO | `count`, `documentIds` | `StartupRecovery` |
| `recovery.temp_swept` | INFO | `count`, `failed` | `StartupRecovery` |

- Every exception is logged by class name only (`error=`). Messages from PDFBox, the JDBC driver and the HTTP client are never logged, because they can quote content or file names.
- Spring AI's reader logs `Processing PDF page: <n>` at INFO. It carries only a page number and stays on.

## 2. Never logged (NFR8.11, NFR8.15)

The file name, the bytes, extracted text, chunk text, embedding inputs and question text, at any level.

`LogSafetyIT` is extended: it uploads a PDF named `SENTINEL-FILENAME-7f3a.pdf` whose text contains `SENTINEL-TEXT-91c2`, at DEBUG for the root logger, through these paths: accepted then ready, a duplicate rejection, a limit failure, a deletion during processing, an embedding retry and a startup recovery. The test fails if either sentinel appears in any captured line.

## 3. Not in scope

No metrics, tracing or alerting in v1 (as for u1 and u2). The request ID arrives with u4 and will be added to these lines then.
