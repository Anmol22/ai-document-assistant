## Review

**Verdict:** READY
**Reviewer:** aidlc-architecture-reviewer-agent
**Date:** 2026-11-14T13:32:03Z
**Iteration:** 1
**Verdict Dictated:** no

### Findings

| ID | Severity | Location | Finding | Required action | Status |
|---|---|---|---|---|---|
| R-01 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/inception/domain-design/components.md > KnowledgeIndex (behaviour, entities.Chunk.references) and DocumentLibrary.depends_on | The "store chunks + switch to ready in ONE transaction" and "delete removes document and chunks in one transaction" guarantees need KnowledgeIndex operations to join a transaction and row lock opened by DocumentLibrary. The Chunk to Document foreign key is also a database-level link from KnowledgeIndex to a table DocumentLibrary owns. Neither appears in KnowledgeIndex's behaviour or dependencies. | State in KnowledgeIndex that its write and delete operations participate in the caller's transaction. Note the foreign key to the documents table as an accepted coupling, or record the transaction contract in ADR-002. | New |
| R-02 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/inception/domain-design/components.md > KnowledgeIndex.depends_on interaction "removes a document's chunks on delete or recovery" | Recovery marks only pending or processing documents failed. By the stated invariant, such documents have no chunks, so removing chunks on recovery is either dead behaviour or contradicts the invariant. | Drop "or recovery" from the KnowledgeIndex interaction and the dependents text. Alternatively, say what recovery cleans up. | New |
| R-03 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/inception/domain-design/components.md > DocumentLibrary behaviour (duplicate detection) | Duplicate rejection is checked on a hash and status. Nothing says it is enforced atomically, so two concurrent uploads of the same file could both pass the check. | Require atomic enforcement, for example a partial unique index on the content hash for non-failed and non-deleted statuses. Record it in DocumentLibrary or ADR-002. | New |
| R-04 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/inception/domain-design/components.md > KnowledgeIndex (startup dimension check) and ModelGateway | The startup check compares the configured embedding dimension with the vector column. Nothing checks the dimension the embedding model really returns. A configured value that matches the column but not the model passes startup and then fails at the first insert, which Ingestion would report as a generic embedding failure. | Say who verifies the model's actual output dimension, for example a probe embedding through ModelGateway at startup. Otherwise state that US4.3 covers only configuration versus schema. | New |
| R-05 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/inception/domain-design/components.md > QuestionAnswering and DocumentLibrary ("which IDs exist") | An existence check accepts a scoped question for a document that is still pending or processing, or failed. Search then returns nothing and the answer is a plain not-found, indistinguishable from "not in the document". | Decide whether the check should expose status so that a not-ready scope gets a distinct response. Otherwise record not-found as the accepted behaviour. | New |
| R-06 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/inception/domain-design/decisions.md > ADR-002 Consequences (Negative) | All of a document's embedded chunks are held in memory before the single write. Combined with "bounded concurrency", the peak heap is the number of concurrent ingestions times the largest document. No bound is stated for the concurrency or for the memory budget. | Name the concurrency limit and the memory assumption, or say it is to be set in NFR design. Tie it to C-22 and NFR6. | New |
| R-07 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/inception/domain-design/components.md > Operations (central error handler) | The error handler maps failures from every component (typed errors from ModelGateway, Ingestion, DocumentLibrary and QuestionAnswering). It has no declared dependency on a shared error vocabulary, so the typed error and code contract has no named owner. | Name where the typed error and code catalogue lives, or note that Operations owns it. | New |

### Validation Tool Results

| Tool | Result | Interpretation |
|---|---|---|
| none declared | n/a | The catalogue was checked by hand. Names are unique. Every depends_on has a matching dependents entry in the opposite component. The graph is acyclic (EvaluationRunner → QuestionAnswering/DocumentLibrary; QuestionAnswering → KnowledgeIndex/ModelGateway/DocumentLibrary; DocumentLibrary → Ingestion/KnowledgeIndex; Ingestion → ModelGateway; Operations → ModelGateway). Document, Chunk and EvaluationCase are each owned once, and the Chunk to Document reference is declared. PostgreSQL and LM Studio appear only as external_dependencies. All six ADRs have Context, Decision, Consequences and Alternatives Rejected, with security noted. Traceability lists all 30 US IDs. The OK targets name real components or entities. The two Deferred rows name `units-generation`, a stage that exists. |

### Summary

The decomposition is sound: it has no cycles, one owner per entity, and a single audited path to LM Studio. A developer can build from it. The remaining points are unstated transaction, concurrency and dimension-check details that the person approving should weigh, none of them blocking.
