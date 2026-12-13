# Monitoring Design: u4-access-operations

Sources: `construction/u4-access-operations/nfr-design/observability-design.md` and `reliability-design.md` (sections 1 and 2), `performance-design.md`, `scalability-design.md`, `security-design.md`, `logical-components.md`, `infrastructure-specification.md` (this stage), `inception/domain-design/components.md` and `construction/u4-access-operations/functional-design/functional-spec.md` (WF-H).

## What changes

The monitoring infrastructure does not change. Logs go to the app's stdout and land in the same bounded Compose JSON-file logs as before. This Unit adds the two operating aids the scope asks for: the health endpoint and the request ID on every log line. There is no metrics backend, tracing or alerting in v1.

## Metrics and KPIs

| Metric | Source | Threshold | Why it matters |
|---|---|---|---|
| Overall health status | `GET /actuator/health` | `UP` expected | One call shows whether the service can answer questions |
| Database status | `components.db.status` | `UP` expected | A `DOWN` here means every data endpoint will fail |
| LM Studio status | `components.lmStudio.status` | `UP` expected | `DEGRADED` overall means questions and new documents will not work, but the library can still be listed and cleared |
| Rejected requests | `request.unauthorized` log lines | none | A burst of them means someone is guessing the key or a client has the wrong one |

## Alerts

None. The owner looks at health and logs on demand. A scheduled alerting service would be a new component, outside v1.

## SLIs and SLOs

None are defined for this Unit beyond the targets in the requirements: health in at most 100 ms warm and 2.5 s worst case (NFR1.12, NFR1.13).

## Logs and tracing

| Question | Where to look |
|---|---|
| What happened to this one request? | Take its `X-Request-Id` from the response header or the error body, then `docker compose logs app` and filter for it |
| Did something fail unexpectedly? | `request.error` lines: request ID, exception class and five stack frames, never the message |
| Did a dependency change state? | `health.changed component=<db or lmStudio> status=<UP or DOWN>`, once per change |
| Is someone sending bad keys? | `request.unauthorized method=<m> keyPresent=<true or false>` |

Useful filter: `docker compose logs app | Select-String "<request id>"` in PowerShell, or `grep` elsewhere.

## Dashboards

None. The Swagger UI page at `/swagger-ui.html` is the interactive view of the API, not a dashboard.

## Log volume and safety

The only change in volume is one health-change line per state change and one `WARN` per rejected request. A line carries the request ID in addition to what it carried before. Log lines hold no document text, chunk text, question, answer, file name or key (observability-design sections 2 to 4), so the rotated files on the Docker Desktop disk hold no confidential content. The extended log-safety test runs in every verify (cicd-pipeline).
