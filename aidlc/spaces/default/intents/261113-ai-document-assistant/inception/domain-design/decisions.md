# Architecture Decision Records: Domain Design

Inputs: `inception/requirements-analysis/requirements.md`, `inception/user-stories/stories.md`, `inception/practices-discovery/team-practices.md`, and `domain-design-questions.md` (Q1–Q3). Catalogue: `components.md`.

---

## ADR-001: A dedicated KnowledgeIndex owns chunks and vector search

**Status:** Accepted (2026-11-14, owner, Q1)

**Context:** Three behaviours touch stored chunks: ingestion writes them, question answering searches them, and delete removes them. pgvector brings specifics that must live somewhere: the vector dimension, the HNSW index, and iterative scans for filtered search (FR4.3). Requirements demand that search sees only ready documents (FR2.5), that a failed ingestion leaves nothing behind, and that delete is complete (FR3.3).

**Decision:** KnowledgeIndex is the only component that owns the Chunk entity and performs similarity search. Other components reach chunks only through it.

**Consequences:**
- *Positive:* all pgvector details and the dimension check (FR7.3) sit in one place. The search invariants can be tested in isolation with Testcontainers.
- *Negative:* there is one more component boundary to maintain, and DocumentLibrary must coordinate transactions across its own table and KnowledgeIndex's.
- *Security:* chunk text is confidential and lives only in this component's table. Its logging is limited to chunk IDs and scores (FR6.3).

**Alternatives Rejected:**
- *Ingestion owns chunks and exposes search:* write-side and read-side concerns would change together for unrelated reasons.
- *QuestionAnswering owns chunks:* ingestion would depend on the answering component.

---

## ADR-002: Chunks are written in the same transaction as the ready switch

**Status:** Accepted (2026-11-14, owner, Q1)

**Context:** The owner requires that search returns only chunks of ready documents, that a failed ingestion leaves no partial chunks, and that delete removes chunks in the same transaction. Embedding an 800-page PDF takes minutes, so holding a database transaction open for that long is not acceptable. A delete can also arrive while processing is under way (FR3.4).

**Decision:** Ingestion is stateless. It returns all embedded chunks of a document, or a typed failure, without writing anything. DocumentLibrary then runs one short transaction: it locks the document row, confirms the document still exists and is `processing`, stores all chunks through KnowledgeIndex, and sets status `ready`. Delete removes the document row and its chunks in one transaction. This gives the invariant **"chunks exist only for ready documents"**, so search needs no status join.

**Consequences:**
- *Positive:* failure can never leave partial chunks (FR2.5, FR2.9). Deleting during processing simply makes the final transaction find no document and discard the chunks (FR3.4). Restart recovery only has to flip statuses (FR2.10). The DocumentLibrary → Ingestion → ModelGateway chain has no cycle.
- *Negative:* all of a document's embedded chunks are held in memory until the final write. For an 800-page PDF this is tens of thousands of vectors, which is acceptable at the design bound (C-22) but is a ceiling to watch (NFR6).
- *Security:* there are no half-indexed states for a confidential document to linger in.

**Alternatives Rejected:**
- *Write chunks incrementally and join on document status in search:* partial chunks would exist on disk after a crash, and every search would need a join and a cleanup path.
- *Ingestion updates the document status itself:* this creates a DocumentLibrary ↔ Ingestion cycle, with two writers of the status.

---

## ADR-003: One ModelGateway is the only path to LM Studio, enforced by ArchUnit

**Status:** Accepted (2026-11-14, owner, Q2)

**Context:** The hardest project rule is confidentiality. No document text may reach a cloud API, and Spring AI's OpenAI client falls back to OpenAI's cloud address when no base URL is set. Resilience requirements also differ by call type: embedding batches during ingestion, and interactive chat within the 15 s p95 budget (NFR1, NFR12).

**Decision:** ModelGateway alone wraps the Spring AI chat and embedding clients. It validates both base URLs against the host allow-list before startup (FR7.2). It applies **separate configurable timeouts** for chat and embeddings, and **retries only on connection errors** with capped backoff, never on timeouts or slow responses. An **ArchUnit test** in `mvnw verify` fails the build if any class outside ModelGateway references the Spring AI model client types.

**Consequences:**
- *Positive:* confidentiality is provable in one place and enforced mechanically (NFR2, US5.6). Not retrying slow responses avoids doubling the load on a busy local GPU and keeps the latency budget predictable.
- *Negative:* a transient slow response fails fast instead of being retried, so the caller sees a 503 and retries manually.
- *Security:* this ADR is the main confidentiality control. Prompts and answers are never logged here either.

**Alternatives Rejected:**
- *Two gateways (chat and embeddings):* the allow-list guarantee would have to be maintained and tested twice.
- *Direct client use in each component:* the confidentiality rule would rest on code review alone.

---

## ADR-004: Citations come from retrieval metadata, and chunks never cross pages

**Status:** Accepted (2026-11-14; derived from FR2.3, FR4.8, FR4.9)

**Context:** Correctness is the product's first promise. A model can invent sources, and a chunk spanning two pages makes "the page" ambiguous.

**Decision:** Ingestion creates page-bound chunks, each with exactly one page number. QuestionAnswering gives the model labelled chunks and accepts only references to those labels. Citations are built from the stored metadata of the referenced chunks: document ID, file name, page and excerpt. An answer with no valid reference becomes the not-found response. Both pieces of logic are written test-first (team Testing Posture).

**Consequences:**
- *Positive:* every citation is real and names one page. Hallucinated sources cannot reach the user.
- *Negative:* text that runs across a page break is split, which can slightly reduce retrieval quality for sentences that span pages. Some correct but unlabelled answers turn into not-found, a deliberate bias toward correctness over answer rate (NFR4 tracks the cost).
- *Security:* chunks are delimited and treated as data, which limits prompt injection from documents (FR4.7).

**Alternatives Rejected:**
- *Let the model write citations in free text:* these cannot be verified and may be hallucinated.
- *Cross-page chunks with page ranges:* this contradicts the single-page citation requirement.

---

## ADR-005: EvaluationRunner is a separate on-demand client module

**Status:** Accepted (2026-11-14, owner, Q3)

**Context:** The evaluation set must measure citation correctness, declines and true end-to-end latency against live LM Studio (FR9, NFR1, NFR3, NFR4). It cannot run in the default build, which must work without LM Studio.

**Decision:** EvaluationRunner lives in its own module in the same repository and is **excluded from the default `mvnw verify`**. It calls the running service's REST API like a real client, reads the service URL and API key from the environment, and runs on demand.

**Consequences:**
- *Positive:* it measures real client-side latency including HTTP. No test code ships in the service image, and the default build stays fast and self-contained.
- *Negative:* there is a second module to maintain, and the owner must remember to run it before releases (the release practice says so).
- *Security:* the API key comes only from the environment and is never committed. Only public sample PDFs are used.

**Alternatives Rejected:**
- *Admin endpoint inside the service:* it adds a runtime attack surface and does not measure the client-side path.
- *On-demand JUnit test:* this risks being pulled into verify by mistake, and it mixes evaluation with unit-test infrastructure.

---

## ADR-006: AccessControl is a cross-cutting filter with an explicit exemption list

**Status:** Accepted (2026-11-14; project rule as amended at Requirements Analysis)

**Context:** One shared API key protects every data endpoint. The health endpoint and the API documentation pages must load without it (FR5.1, FR8.1).

**Decision:** AccessControl is a request filter that runs before any controller. It exempts only health and the documentation paths, compares keys in constant time, returns 401 without detail, and refuses startup without a configured key. Nothing calls it, and it calls nothing.

**Consequences:**
- *Positive:* one place defines what is public, and a test asserts the exemption list exactly.
- *Negative:* no per-user identity, so actions can't be attributed to a person (accepted in scope).
- *Security:* the documentation pages expose only the API shape, never data. The service port is bound to localhost by default (NFR7).

**Alternatives Rejected:**
- *Per-controller key checks:* an endpoint can easily be forgotten.
- *No exemptions:* Swagger UI could not load in a browser (owner's RA-Q5 answer).
