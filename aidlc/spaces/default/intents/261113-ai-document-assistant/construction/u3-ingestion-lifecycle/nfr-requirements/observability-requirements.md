# Observability Requirements: u3-ingestion-lifecycle

Sources: `inception/requirements-analysis/requirements.md` (NFR8, FR6.2, FR6.3), `construction/u3-ingestion-lifecycle/functional-design/rules.md` (BR15.5) and `functional-spec.md` (WF-U, WF-I, WF-S), and `inception/contract-design/contract-summary.md` (C2).

| ID | Requirement | Verified by |
|---|---|---|
| NFR8.12 | Lifecycle events are logged with the document ID: `document.accepted` (sizeBytes, durationMs), `document.rejected` (code, sizeBytes), `ingestion.started`, `ingestion.chunked` (u1), `ingestion.completed` (chunks, pages, durationMs), `ingestion.failed` (reason), `ingestion.cancelled`, `ingestion.skipped`, `document.deleted` (status at deletion, chunks removed) | Log-capture tests per event |
| NFR8.13 | Retries are logged as `model.embed.retry` with the attempt, the failure kind (`connection`, `http_5xx`) and the profile. Final failures are logged as `model.embed.failed` with the kind | Gateway log-capture test |
| NFR8.14 | Startup recovery logs `recovery.interrupted` with the count and each document ID, and `recovery.temp_swept` with the count of files removed | Startup recovery test |
| NFR8.15 | No lifecycle or retry log line carries the file name, the bytes or extracted text at any level (extends u1 NFR8.1, NFR8.11) | `LogSafetyIT` at DEBUG with sentinels |

Metrics, tracing and alerting: none in v1, as for u1 and u2. The request ID arrives with u4.
