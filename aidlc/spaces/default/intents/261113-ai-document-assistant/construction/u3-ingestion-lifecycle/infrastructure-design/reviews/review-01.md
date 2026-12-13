## Review

**Verdict:** READY
**Reviewer:** aidlc-architecture-reviewer-agent
**Date:** 2026-11-17T12:01:16Z
**Iteration:** 1
**Verdict Dictated:** no

### Findings

| ID | Severity | Location | Finding | Required action | Status |
|---|---|---|---|---|---|
| R-01 | Major | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u3-ingestion-lifecycle/infrastructure-design/infrastructure-specification.md > §1 "Abandoned threads"; monitoring-design.md > "Did a hostile PDF get stuck?" | The design says that when an abandoned thread is still alive after a second `extraction-timeout`, "the health endpoint (u4) reports ingestion as degraded". The shared contract has no interface for this. `contract-summary.md` C3 lists only `Ingestion.process` for the ingestion package, and the health schema has a DEGRADED status but no ingestion signal. Until u4 exists, and unless a signal is agreed, a stuck extraction leaves the worker blocked, every later upload is accepted `202` and sits `pending` forever, and the only trace is one WARN log line. | Name the in-process hook u3 exposes for health (for example a method on the ingestion component returning stuck/abandoned state) and record it as an additive C3 change that u4 consumes. Or state that in u3 the signal is log-only, and state the owner-visible symptom (documents stay `pending`) in monitoring-design.md. | New |
| R-02 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u3-ingestion-lifecycle/infrastructure-design/infrastructure-specification.md > §1 "Concurrency" and the heap budget table | The "at most one abandoned thread" cap is stated globally, but the per-extra-worker figure of about 600 MB assumes one abandoned slot per worker, so the two statements disagree for `concurrency: 2`. Also, `mem_limit: 1536m` is hard-coded in `docker-compose.yml` while the startup check accepts `INGESTION_CONCURRENCY=2`. Setting it to 2 without editing the compose file gives a heap of about 1,150 MB against a need of about 1,750 MB, which ends in an `OutOfMemoryError` that fails healthy documents. The Dockerfile uses `MaxRAMPercentage=75`, so a limit that was never raised silently shrinks the headroom. | Make the cap per worker or global, and size the table to match. Drive `mem_limit` from an env variable (for example `APP_MEM_LIMIT`, default 1536m) documented next to `INGESTION_CONCURRENCY`, or have the startup check fail when the max heap is below the figure the chosen concurrency needs. | New |
| R-03 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u3-ingestion-lifecycle/infrastructure-design/cicd-pipeline.md > "Rollback" | The claim that the previous image runs fine against the `V2` schema is unverified for one case. The current u1 code (`DocumentRepository`, `V1__baseline.sql`) has no duplicate handling. After `V2`, the partial unique index on `content_hash` makes a duplicate upload through the old image fail on the database constraint, probably as a 500 rather than a clean 409. Whether Flyway in the old image tolerates the applied-but-unknown `V2` also isn't stated. | Add a rollback test or note: the old image against the `V2` schema starts (Flyway ignores future migrations) and a duplicate upload returns an error that the owner is told to expect. Otherwise correct the "doesn't break u2 code" sentence. | New |
| R-04 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u3-ingestion-lifecycle/infrastructure-design/infrastructure-specification.md > §1 heap budget | The budget fills the heap to the byte (250 + 300 + 300 + 300 = 1,150 MB of 1,152 MB). Non-heap memory (metaspace, thread stacks, direct buffers, PDFBox native use) must fit in the remaining 384 MB of the 1,536 MB limit. The figures are estimates with no measurement behind them. | Add a Build and Test step that measures peak RSS and heap with the 50 MB / 2,000-page samples at `concurrency: 1`, with one deliberately abandoned thread, and adjust `mem_limit` from the result. | New |

### Validation Tool Results

| Tool | Result | Interpretation |
|---|---|---|
| aidlc engine sensor-traceability --stage infrastructure-design | `{"pass":true,"gaps":[],"orphans":[],"missing_from_table":[],"missing_from_upstream_ids":[],"invalid_entries":[],"invalid_targets":[],"findings_count":0}` | Traceability is structurally clean. The findings above concern the contract boundary and sizing, not IDs |

### Summary

The design is implementable on the existing Compose stack and answers the NFR-design heap Major with a concrete `mem_limit`, a narrowed concurrency range and a single abandoned-thread cap. The one real gap is that the stuck-extraction signal depends on a u4 health hook that no shared contract defines. The remaining points are sizing and rollback details. With one Major and no Critical the verdict is READY.
