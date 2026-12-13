## Review

**Verdict:** NOT-READY
**Reviewer:** aidlc-architecture-reviewer-agent
**Date:** 2026-11-15T12:09:32Z
**Iteration:** 1
**Verdict Dictated:** no

### Findings

| ID | Severity | Location | Finding | Required action | Status |
|---|---|---|---|---|---|
| R-01 | Major | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u3-ingestion-lifecycle/functional-design/functional-spec.md > WF-I step 4; rules.md > BR15.4 | The design has the worker check that the document still exists before each embedding batch. In the shared contract (C3), `ModelGateway.embed(List<String>)` takes the whole list and does the batching internally (u1's `LmStudioModelGateway.embed` loops over `embeddingBatchSize`). `Ingestion.process(byte[], String)` is a single stateless call. So the worker never has control between batches, and the cancellation point in AC3.3.1 has no place to run. As written, a deleted document keeps embedding until the whole call returns. | Specify how the per-batch check happens. Either the worker drives the batching, or a cancellation callback or check is added to the `embed` and `process` contracts. Record this as an additive C3 change. Also say what a cancelled call returns. | New |
| R-02 | Major | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u3-ingestion-lifecycle/functional-design/rules.md > BR13.6; entities.md > IngestionSettings.ingestionRetries; functional-spec.md > Configuration | BR13.6 gives ingestion calls a retry policy (connection errors and 5xx, 2 times, 200/400 ms) and says question calls keep connection-only retries. But `ModelGateway.embed` has one retry policy and one `maxRetries` property (`MODEL_MAX_RETRIES`, "connection errors only"), shared by ingestion and question embedding. C5 declares embeddings retry "connection errors only". Nothing says how the gateway tells the two callers apart or where 5xx retry is added. The two config sources also disagree: entities.md defines a separate `ingestionRetries`, while the spec's configuration table reuses `MODEL_MAX_RETRIES`. | Define the gateway change: a per-call retry policy or a separate ingestion embed method. Say which setting controls ingestion retries and make entities.md and the configuration table agree. Note the C3 and C5 amendment. | New |
| R-03 | Major | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u3-ingestion-lifecycle/functional-design/functional-spec.md > WF-I and Document lifecycle; entities.md > Document.failureReason | The failure paths cover only `UNREADABLE_PDF`, `NO_EXTRACTABLE_TEXT`, `EMBEDDING_UNAVAILABLE` and `INTERRUPTED`. Other failures are not covered: an unexpected runtime error, a database error in the ready transaction (u1 BR3.1 says "marked failed" with no reason), a malformed embedding reply (BR13.6 lists it as "not retried" with no stated outcome), or a worker error after the row is deleted. The failure reason set is closed in C1. So a document can stay `processing` until the next restart, and it holds its hash that whole time, which blocks re-upload as a duplicate (BR12.1). | Define the catch-all outcome in WF-I. Either map these to an existing reason, or add one additive code, such as `INTERNAL_ERROR` as a failure reason. State that the worker always reaches a terminal state and cleans up the temp file. Say what happens when the row has been deleted during failure handling. | New |
| R-04 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u3-ingestion-lifecycle/functional-design/rules.md > BR13.1 vs functional-spec.md > WF-U step U8 | BR13.1 says the queue gets "the path, never the bytes". Step U8 says the document ID is queued. BR13.3 also says "queue of document ids". | Pick one (the ID, with the path derived from it) and make the three places agree. | New |
| R-05 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u3-ingestion-lifecycle/functional-design/rules.md > BR15.2 and functional-spec.md > WF-I step 2 | Delete removes the temp file while a worker may be about to read it. A read failure on a vanished file would fall under "cannot be opened", so the worker might record `UNREADABLE_PDF`. The doc never says the worker should treat a missing file or missing row as a cancellation and not as a failure. | Add a rule: if the temp file or the row is missing when the worker reads it, treat the document as deleted, stop, and log `ingestion.cancelled`. | New |

### Validation Tool Results

| Tool | Result | Interpretation |
|---|---|---|
| aidlc engine sensor-traceability --stage functional-design | `{"pass":true,"gaps":[],"orphans":[],"missing_from_table":[],"missing_from_upstream_ids":[],"invalid_entries":[],"invalid_targets":[],"findings_count":0}` | Story and rule traceability is structurally complete. It says nothing about the interface and failure-path gaps above. |

### Summary

Traceability is clean, and the rules cover the stories (US2.3 to US2.9, US3.1 to US3.3). The design still can't be built as written. The per-batch cancellation and the ingestion-only 5xx retry both depend on a gateway contract that doesn't allow them, and the failure model leaves a document able to stay stuck in `processing` and block re-upload. Fix those three, and the unit is likely READY.
