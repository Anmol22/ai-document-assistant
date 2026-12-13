## Review

**Verdict:** READY
**Reviewer:** aidlc-architecture-reviewer-agent
**Date:** 2026-11-15T01:14:24Z
**Iteration:** 1
**Verdict Dictated:** no

### Findings

| ID | Severity | Location | Finding | Required action | Status |
|---|---|---|---|---|---|
| R-01 | Major | aidlc/spaces/default/intents/261113-ai-document-assistant/inception/contract-design/contract-summary.md > C3 ingestion/index records (ChunkToStore) and C4 chunks.embedding_model | The chunks table and the Chunk entity require embedding_model, and the README must say a model change forces re-embedding. But ChunkToStore has no embeddingModel field, and ModelGateway exposes no way to read the model name. Nothing in the contract says who fills the column. | Add an embeddingModel field to ChunkToStore, or a modelName() operation on ModelGateway that KnowledgeIndex callers pass in. State who sets the value. | New |
| R-02 | Minor | contract-summary.md > C3 startup_checks (probeEmbeddingDimension) | The dimension check needs both the vector column's dimension and the gateway's probe. KnowledgeIndex has no operation that exposes the column dimension. The index package may not reference gateway because of the ArchUnit rule, so the owner of the check is undefined. | Name the wiring owner, such as a startup configuration class, and add a dimension accessor to KnowledgeIndex, or have it take the probed dimension as an argument. | New |
| R-03 | Minor | contract-summary.md > C3 gateway (ModelUnavailableException) and C2 LLM_UNAVAILABLE | The catalogue says ModelGateway throws LLM_UNAVAILABLE, but C3 lists a separate ModelUnavailableException. It is not stated whether it extends CatalogueException. That would make gateway depend on the operations package, which the component catalogue does not show. Ingestion must also catch it to produce Failure(EMBEDDING_UNAVAILABLE). | State the exception hierarchy and the allowed gateway to operations dependency. State that Ingestion catches it for embedding and QuestionAnswering lets it propagate as 503. | New |
| R-04 | Minor | contract-summary.md > C1 paths (getDocument, deleteDocument, askQuestion) and Problem schema | Several error cases from the requirements have no matching response or field. There is no 400 for a malformed path UUID (MALFORMED_REQUEST) and no 500 INTERNAL_ERROR on any operation. FR4.1 says an invalid body returns 400 "naming the field", but Problem has no field-error extension. | Add 400 and 500 responses to the relevant operations. Add an invalidFields extension, or require that detail names the field without echoing question text. | New |
| R-05 | Minor | contract-summary.md > C1 AnswerResponse.answer and FR4.12 | The schema says the not-found answer is "the fixed not-found message". FR4.12 requires a different message when the library has no ready documents. Clients and the evaluation module that treat the message as fixed would be wrong. | State that there are two fixed messages. Say that clients rely on answered=false and not on the text. | New |
| R-06 | Minor | contract-summary.md > C3 documents (DocumentView) and C4 documents table | DocumentView is listed as public but has no definition. DocumentLibrary has no cancellation or re-check operation in C3. That is acceptable if the logic stays inside the package, but the summary should say so. The documents.status column has no CHECK constraint on the four allowed values. QuestionRequest does not say what an empty documentIds array means: unscoped or an empty scope. | Define DocumentView or drop it. Note that cancellation is internal to the documents package. Add a status CHECK constraint. Define the empty documentIds array behaviour (recommend treating it as unscoped, or returning 400). | New |

### Validation Tool Results

| Tool | Result | Interpretation |
|---|---|---|
| (none declared) | Not run | No validation tools declared for this stage. Checks were done by reading the artifact against requirements.md and components.md. |

### Summary

The contracts are broadly sound. The C1 status codes, the 200 for not-found, citations without a score, the C2 catalogue and the C4 duplicate-guard index and cascade invariant match the requirements and the component catalogue. The one notable gap is that nothing carries embedding_model from ingestion to storage. The rest are clarifications that can be fixed in Unit design without reworking the contracts.
