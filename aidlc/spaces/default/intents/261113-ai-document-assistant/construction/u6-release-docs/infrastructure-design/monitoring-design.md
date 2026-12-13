# Monitoring Design: u6-release-docs

Sources: `nfr-design/security-design.md` (output rules, NFR8.24), `infrastructure-specification.md` in this folder, `HealthController` (`GET /actuator/health`), and the earlier Units' observability work (request IDs, health transitions, log-safety rules).

This Unit adds no metric, dashboard or alert to the service. There is no monitoring stack on the laptop (v1 is one owner on one machine), so "monitoring" here means what the owner can see about a release and about the stack's health afterwards, with the means that already exist.

## What a release shows

| Signal | Where | Rule |
|---|---|---|
| Step progress | the script's `release:` lines, one per step | step name, version, file names, counts, durations, status codes only (NFR8.24) |
| Health after a deploy | step 6 polls `GET /actuator/health` | prints the HTTP status and the overall `status` word; on `DOWN` it also prints which of `db` and `lmStudio` is down, read from the component status words in the health body, never any other body content |
| App crash loop | step 6 checks the container state | an `app` that is not running, or `restarting` for more than 20 s, fails at once and points at `docker compose logs app` |
| Smoke result | `scripts/smoke.*` output | unchanged: status, document id, durations, citation file name and page |
| Release record | `backups/release-history.log`, one line per attempt | UTC time, version, previous image tag or `none`, backup file name, result (`passed`, or the failing step name). No secret, no content. Git-ignored with the rest of `backups/` |

## What stays running afterwards

| Signal | Where | Owner action |
|---|---|---|
| Health | `GET /actuator/health` (no key); the service logs a line on each change of the database or LM Studio status (u4) | check after a deploy or when an answer fails; the README says how |
| Request IDs and timings | the service log (`docker compose logs app`); every request carries an ID (NFR8) | the README shows how to find a request by its ID |
| Disk use of backups | `backups/` folder size | the README tells the owner to prune old dumps; the release prints the new dump's size and the folder's total size so growth is visible |

## Alerts and SLOs

None. There is no pager, no monitoring host and no shared users (single-owner laptop deployment). The measured targets are the evaluation command's (NFR1, NFR3, NFR4), run by hand before a release tag. Adding alerting is outside this version.

## Log safety

The release scripts print nothing from a response body and nothing from `.env`. The history log and every line the scripts print are checked by the tests in `ReleaseSafetyTest` (NFR7.23, NFR8.24).
