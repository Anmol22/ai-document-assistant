# Logical Components: u2-grounded-answering

Sources: `construction/u2-grounded-answering/nfr-requirements/` (all six), `construction/u2-grounded-answering/functional-design/functional-spec.md`, `inception/contract-design/contract-summary.md` (C1–C3), `inception/domain-design/components.md`, and this stage's design files.

## Component inventory

All components live in the one service (a modular monolith). u2 adds no deployable, container or external dependency.

| Component (package) | u2 change | NFR patterns applied | Failure domain |
|---|---|---|---|
| **QuestionAnswering** (`answering`) | New `QuestionValidator`, `ScopeResolver` and `ReplyInterpreter`. `QuestionAnswering` reorders to WF-A. `PromptBuilder` gains the `NOT_FOUND` instruction and case-insensitive delimiter escaping | Model-free checks first; defence-in-depth citations; log safety | Per request |
| **ModelGateway** (`gateway`) | Adds `embedQuery` (10 s client), `ChatReply(text, finishReason)`, the one-permit fair chat semaphore, `ModelBusyException`, and typed failure kinds | Timeouts, bounded retries, bulkhead | Shared: LM Studio and the GPU |
| **KnowledgeIndex** (`index`) | `search` uses iterative scans with per-query `SET LOCAL` settings and an outer re-sort | Index fast path; tunable scan limit (ADR-011) | Shared: PostgreSQL |
| **DocumentLibrary** (`documents`) | Adds `readyIds(Set<UUID>)` and `allReadyIds()` (C3 addition) | Primary-key lookups only | Shared: PostgreSQL |
| **Operations** (`operations`, u4) | Catalogue gains `LLM_BUSY` 429 with `Retry-After`. Until u4, u1's `ProblemHandler` renders it | Stable error codes | Per request |

## Interfaces added (contract C3 additions)

```text
gateway:   float[] embedQuery(String text)            // 10 s read timeout; same retries
           ChatReply chat(String system, String user) // replaces String chat(...); finishReason added
           record ChatReply(String text, Optional<String> finishReason)
           class ModelBusyException                    // separate type, code LLM_BUSY (429)
documents: Set<UUID> readyIds(Set<UUID> ids)
           Set<UUID> allReadyIds()
index:     search(float[] query, int topK, Set<UUID> readyIds)  // scope always explicit
```

- **`ModelBusyException`** is a separate type from `ModelUnavailableException`, so the two map to different codes (`429` against `503`).
- **`chat` signature change.** Every caller is updated in the same change, as contract C3 requires.
- **`search` signature.** It replaces `Optional<Set<UUID>>` with an explicit ready-ID set, so the readiness rule (BR7.2) can't be bypassed by passing "no filter".

## Failure domains and blast radius

| Failure | Blast radius | Containment |
|---|---|---|
| LM Studio down | All questions needing a model, and ingestion | `503` within seconds. No-model paths still answer (reliability §4) |
| LM Studio slow or busy | Questions queue | One-permit bulkhead, a 20 s wait then `429`, a 30 s chat timeout |
| PostgreSQL down | Everything | `500`; health endpoint (u4) |
| Hostile document text | Its own question's answer text | Interpretation and citation layers (security §1). Citations can't be forged |

## Shared resources

- **GPU and LM Studio,** shared by question chat, question embeddings and ingestion embeddings. Only chat is gated in the service.
- **PostgreSQL connection pool,** shared by questions and ingestion. Questions hold a connection only for their short lookups.
