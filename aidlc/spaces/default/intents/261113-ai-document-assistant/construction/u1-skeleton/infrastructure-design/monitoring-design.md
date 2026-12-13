# Monitoring Design: u1-skeleton

Implements `construction/u1-skeleton/nfr-design/observability-design.md` on the laptop deployment described in `infrastructure-specification.md`. There is no monitoring stack in v1: logs go to the container's stdout, read with `docker compose logs`.

## Metrics & KPIs

| Metric | Source | Threshold | Why it matters |
|---|---|---|---|
| Question end-to-end duration (`question.completed durationMs`) | `app` logs | Watched against 15 s; p95 is computed by u5 | NFR1 latency target |
| Ingestion duration and chunk count (`ingestion.completed`) | `app` logs | None in the skeleton; first 800-page reading in u3 | NFR6 capacity |
| Retrieval scores (`retrieval.result chunkId score`) | `app` logs | None; used to tune the u2 threshold | Answer correctness (R1) |
| Ingestion failures (`ingestion.failed reason=<code>`) | `app` logs | Any occurrence | Visibility of LM Studio or PDF problems |

## Alerts

| Alert | Condition | Severity | Routes to |
|---|---|---|---|
| Startup refused | `app` exits on a startup check (allow-list, key, dimension, model mismatch) | High | Owner, through the Compose exit status and log message |
| Smoke check failed | `scripts/smoke.ps1` returns non-zero | High | Owner, at the terminal running the release or verification |

There is no paging or alerting service in v1 (single-user laptop).

## SLIs / SLOs

| SLI | SLO target | Measurement window |
|---|---|---|
| End-to-end answer latency | p95 ≤ 15 s | Per evaluation run (u5), on the reference laptop |
| Citation correctness | 0 wrong-page citations, 5/5 declines | Per evaluation run (u5) |

## Logs & Tracing

- **Aggregation:** Docker's default JSON-file logging driver, with `max-size: 10m` and `max-file: 3` set in Compose to bound disk use. Logs are read with `docker compose logs app`.
- **Content rule:** IDs, codes, counts, durations and scores only, never text (NFR8.1). Failure reasons are logged as their enum code, never as exception messages from PDF content.
- **Tracing:** none in v1. Request-ID correlation is added by u4.
- **Dashboards:** none in v1. The u5 evaluation report is the quality and latency view.
