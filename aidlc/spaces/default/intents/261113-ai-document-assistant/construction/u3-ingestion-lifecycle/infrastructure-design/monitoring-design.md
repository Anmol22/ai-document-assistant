# Monitoring Design: u3-ingestion-lifecycle

Sources: `construction/u3-ingestion-lifecycle/nfr-design/observability-design.md` and `reliability-design.md` (§3, §4), `infrastructure-specification.md` (this stage), `inception/domain-design/components.md`, and the u1 monitoring setup (Compose JSON-file log driver, `max-size 10m`, `max-file 3`).

## What changes

Nothing in the monitoring infrastructure. u3's events (observability-design §1) go to the app's stdout and land in the same bounded Compose JSON-file logs as u1 and u2. There is no metrics backend, tracing or alerting in v1.

## How the owner watches ingestion

| Question | Where to look |
|---|---|
| Is a document still being processed? | `GET /documents` (status per document) |
| Why did a document fail? | `failureReason` in `GET /documents/{id}`; `ingestion.failed reason=… limit=…` in `docker compose logs app` |
| Did a hostile PDF get stuck? | `ingestion.extraction.abandoned` and `ingestion.extraction.stuck` (WARN). The health endpoint reports ingestion as degraded once u4 lands |
| Did a restart interrupt work? | `recovery.interrupted count=… documentIds=…` at startup |
| Is LM Studio flaky? | `model.embed.retry` and `model.embed.failed` lines |

Useful filter: `docker compose logs app | Select-String "ingestion\.|recovery\.|model\.embed"` (PowerShell) or `grep -E` on other systems. The README (u6) lists these.

## Log volume

Each document adds about 5 to 10 lines, plus Spring AI's `Processing PDF page` INFO line every 10% of pages. Bulk loading 50 documents adds well under 1 MB, inside the 30 MB rotation budget.

## Safety

Log lines carry no file names or document text (observability-design §2), so the rotated JSON files on the Docker Desktop disk hold no confidential content.
