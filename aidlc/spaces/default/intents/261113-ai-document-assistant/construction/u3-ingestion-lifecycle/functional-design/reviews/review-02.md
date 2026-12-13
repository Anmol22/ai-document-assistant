## Review

**Verdict:** READY
**Reviewer:** aidlc-architecture-reviewer-agent
**Date:** 2026-11-15T12:11:59Z
**Iteration:** 2
**Verdict Dictated:** no

### Findings

| ID | Severity | Location | Finding | Required action | Status |
|---|---|---|---|---|---|
| R-01 | Major | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u3-ingestion-lifecycle/functional-design/functional-spec.md > WF-I step 4; rules.md > BR15.4 | The design has the worker check that the document still exists before each embedding batch. In the shared contract (C3), `ModelGateway.embed(List<String>)` takes the whole list and does the batching internally (u1's `LmStudioModelGateway.embed` loops over `embeddingBatchSize`). `Ingestion.process(byte[], String)` is a single stateless call. So the worker never has control between batches, and the cancellation point in AC3.3.1 has no place to run. As written, a deleted document keeps embedding until the whole call returns. | Specify how the per-batch check happens. Either the worker drives the batching, or a cancellation callback or check is added to the `embed` and `process` contracts. Record this as an additive C3 change. Also say what a cancelled call returns. | Resolved (reviewer) |
| R-02 | Major | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u3-ingestion-lifecycle/functional-design/rules.md > BR13.6; entities.md > IngestionSettings.ingestionRetries; functional-spec.md > Configuration | BR13.6 gives ingestion calls a retry policy (connection errors and 5xx, 2 times, 200/400 ms) and says question calls keep connection-only retries. But `ModelGateway.embed` has one retry policy and one `maxRetries` property (`MODEL_MAX_RETRIES`, "connection errors only"), shared by ingestion and question embedding. C5 declares embeddings retry "connection errors only". Nothing says how the gateway tells the two callers apart or where 5xx retry is added. The two config sources also disagree: entities.md defines a separate `ingestionRetries`, while the spec's configuration table reuses `MODEL_MAX_RETRIES`. | Define the gateway change: a per-call retry policy or a separate ingestion embed method. Say which setting controls ingestion retries and make entities.md and the configuration table agree. Note the C3 and C5 amendment. | Resolved (reviewer) |
| R-03 | Major | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u3-ingestion-lifecycle/functional-design/functional-spec.md > WF-I and Document lifecycle; entities.md > Document.failureReason | The failure paths cover only `UNREADABLE_PDF`, `NO_EXTRACTABLE_TEXT`, `EMBEDDING_UNAVAILABLE` and `INTERRUPTED`. Other failures are not covered: an unexpected runtime error, a database error in the ready transaction (u1 BR3.1 says "marked failed" with no reason), a malformed embedding reply (BR13.6 lists it as "not retried" with no stated outcome), or a worker error after the row is deleted. The failure reason set is closed in C1. So a document can stay `processing` until the next restart, and it holds its hash that whole time, which blocks re-upload as a duplicate (BR12.1). | Define the catch-all outcome in WF-I. Either map these to an existing reason, or add one additive code, such as `INTERNAL_ERROR` as a failure reason. State that the worker always reaches a terminal state and cleans up the temp file. Say what happens when the row has been deleted during failure handling. | Resolved (reviewer) |
| R-04 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u3-ingestion-lifecycle/functional-design/rules.md > BR13.1 vs functional-spec.md > WF-U step U8 | BR13.1 says the queue gets "the path, never the bytes". Step U8 says the document ID is queued. BR13.3 also says "queue of document ids". | Pick one (the ID, with the path derived from it) and make the three places agree. | Unresolved |
| R-05 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u3-ingestion-lifecycle/functional-design/rules.md > BR15.2 and functional-spec.md > WF-I step 2 | Delete removes the temp file while a worker may be about to read it. A read failure on a vanished file would fall under "cannot be opened", so the worker might record `UNREADABLE_PDF`. The doc never says the worker should treat a missing file or missing row as a cancellation and not as a failure. | Add a rule: if the temp file or the row is missing when the worker reads it, treat the document as deleted, stop, and log `ingestion.cancelled`. | Resolved (reviewer) |
| R-06 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u3-ingestion-lifecycle/functional-design/rules.md > BR13.1 statement and Rules Summary BR13.1 row | The wording says the path is queued, but the logic and workflows queue the document ID. This is the open R-04, and it is the only inconsistency left. It does not block implementation, because the logic text is unambiguous. | Reword the BR13.1 statement and the summary row to say the document ID is queued and the path is derived from it. | New |

> R-01 Reviewer note: functional-spec.md now has a "How cancellation and retries plug into the components" table. `Ingestion.process(pdf, fileName, cancellation)` batches itself, asks the cancellation check before each batch and returns `IngestionResult.Cancelled`. DocumentLibrary supplies the check. BR15.4 matches. It is recorded as an additive C3 change.

> R-02 Reviewer note: `ModelGateway.embed(texts, RetryProfile)` with `INGESTION` and `QUERY` profiles is defined, and both share the existing `MODEL_MAX_RETRIES` and backoff settings. entities.md (`embeddingRetryProfile`, explicitly not a setting), BR13.6 and the configuration table now agree. The `ingestionRetries` setting is gone.

> R-03 Reviewer note: BR13.8 and WF-I step 7 add a catch-all that ends in `failed(INTERRUPTED)`, written in a separate transaction only if the row still exists. Startup recovery is the backstop. Temp-file cleanup is on every path (step 6, BR13.2).

> R-04 Reviewer note: BR13.1 `statement` still says "only its path waits in the queue", and the Rules Summary row says "only the path is queued". Its own `logic`, BR13.3 and WF-U step U8 queue the document ID.

> R-05 Reviewer note: BR15.4 and WF-I step 2 now treat a missing temp file with a missing row as a cancellation. A missing file with the row still present ends `failed(INTERRUPTED)`.

### Validation Tool Results

| Tool | Result | Interpretation |
|---|---|---|
| aidlc engine sensor-traceability --stage functional-design | PASS: {"pass":true,"gaps":[],"orphans":[],"missing_from_table":[],"missing_from_upstream_ids":[],"invalid_entries":[],"invalid_targets":[],"findings_count":0} | traceability.json is complete and valid. |

### Summary

The three Major findings are closed. Cancellation now has a hook in the C3 `Ingestion.process` contract, ingestion retries are a gateway retry profile, and a catch-all guarantees every run ends in a terminal state. One Minor wording inconsistency remains (R-04), which does not block READY.
