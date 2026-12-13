# Component Catalogue: AI Document Assistant

Inputs: `inception/requirements-analysis/requirements.md`, `inception/user-stories/stories.md`, `inception/practices-discovery/team-practices.md`. Decisions are recorded in `decisions.md` (ADR-001 to ADR-006).

Components are code we write. PostgreSQL/pgvector and LM Studio are external dependencies. Deployment topology is decided in Units Generation.

```yaml
components:
  - name: DocumentLibrary
    summary: Owns documents and their lifecycle, from upload to ready, failed or deleted.
    behaviour: >
      Validates uploads (PDF signature and content type, non-empty, size limit from configuration).
      Computes the SHA-256 content hash and rejects a duplicate while a document with the same hash is
      pending, processing or ready; a failed or deleted earlier copy does not block re-upload. Creates the
      document as pending and submits it for background processing with bounded concurrency. Drives the
      status transitions pending -> processing -> ready | failed and records the failure reason. On success
      it stores all chunks through KnowledgeIndex and switches the document to ready in ONE transaction, after
      re-checking that the document still exists (a delete during processing cancels it). Delete removes the
      document and its chunks in one transaction. On startup it marks every pending or processing document
      failed with reason INTERRUPTED. The original file name is metadata only, never a filesystem path.
    responsibilities:
      - Upload validation, duplicate detection and document creation
      - The document status lifecycle and failure reasons
      - Orchestrating background ingestion, and the atomic "store chunks + mark ready" step
      - List, get and delete documents, including cancellation of in-flight processing
      - Restart recovery of interrupted documents
      - Telling QuestionAnswering which requested document IDs exist
    depends_on:
      - component: Ingestion
        interaction: hands an accepted PDF over for page extraction, chunking and embedding; receives the embedded chunks or a typed failure
        style: async
      - component: KnowledgeIndex
        interaction: stores a document's chunks in the same transaction as the ready switch; removes a document's chunks on delete or recovery
        style: sync
    dependents:
      - component: QuestionAnswering
        interaction: checks that the document IDs in a scoped question exist
      - component: EvaluationRunner
        interaction: uploads the sample PDFs and polls their status over the REST API
    external_dependencies:
      - name: PostgreSQL
        kind: database
        purpose: document records and statuses
    entities:
      - name: Document
        identifier: id
        attributes: [id, fileName, contentHash, sizeBytes, status, failureReason, pageCount, uploadedAt, updatedAt]

  - name: Ingestion
    summary: Turns a PDF into page-bound, embedded chunks.
    behaviour: >
      Extracts text page by page, numbering pages from 1 in physical order. Skips pages without text and
      fails with NO_EXTRACTABLE_TEXT when no page has text. Fails with UNREADABLE_PDF for protected or corrupt
      files. Splits each page's text into chunks that never cross a page boundary, each carrying its page
      number and chunk index. Obtains embeddings through ModelGateway, and fails with EMBEDDING_UNAVAILABLE when
      the gateway gives up. Holds no state and writes nothing to storage, so a failure can never leave partial
      chunks.
    responsibilities:
      - Per-page text extraction and page numbering
      - Page-bound chunking
      - Requesting embeddings for chunks
      - Classifying extraction and embedding failures into typed reasons
    depends_on:
      - component: ModelGateway
        interaction: embeds chunk text
        style: sync
    dependents:
      - component: DocumentLibrary
        interaction: processes an accepted document in the background
    external_dependencies: []
    entities: []

  - name: KnowledgeIndex
    summary: Sole owner of stored chunks, their vectors and similarity search.
    behaviour: >
      Persists chunks with their embeddings and the embedding model name. Its invariant is that chunks exist
      only for ready documents, because they are written in the same transaction as the ready switch and
      removed in the same transaction as a delete. Search therefore returns only chunks of ready documents.
      Similarity search returns the top K chunks, optionally restricted to a set of document IDs, using pgvector
      iterative index scans so a narrow filter still yields up to K results. It reports similarity scores to its
      caller only, and logs chunk IDs and scores, never text. At startup it checks that the configured
      embedding dimension matches the vector column, and refuses to start on a mismatch.
    responsibilities:
      - Chunk and vector storage
      - Filtered top-K similarity search with scores
      - Removing all chunks of a document
      - The startup check of the embedding dimension against the vector column
    depends_on: []
    dependents:
      - component: DocumentLibrary
        interaction: stores chunks atomically with the ready switch; removes chunks on delete or recovery
      - component: QuestionAnswering
        interaction: retrieves the most relevant chunks for a question
    external_dependencies:
      - name: PostgreSQL with pgvector (>= 0.8)
        kind: database
        purpose: chunk text, metadata and vectors, and the HNSW index with iterative scans
    entities:
      - name: Chunk
        identifier: id
        attributes: [id, documentId, fileName, pageNumber, chunkIndex, text, embedding, embeddingModel]
        references:
          - entity: Document
            owned_by: DocumentLibrary
            relationship: each Chunk belongs to exactly one Document and is removed with it

  - name: QuestionAnswering
    summary: Answers a question from retrieved chunks, with validated citations or an honest not-found.
    behaviour: >
      Validates the question (not blank, at most 2,000 characters) and any document IDs, rejecting unknown
      IDs with their list. Embeds the question through ModelGateway and retrieves the top K chunks from
      KnowledgeIndex. Keeps only chunks at or above the relevance threshold, and with none returns the fixed
      not-found response without calling the chat model. Otherwise it builds a grounded prompt: system
      instructions separate from labelled, delimited chunks, with document text treated as data. It calls the
      chat model through ModelGateway and maps the labels the answer references back to the supplied chunks.
      Citations (documentId, fileName, page, excerpt of about 200 characters) come only from retrieval
      metadata. Unknown labels are dropped and duplicates are merged. An answer with no valid citation, or a
      model decline, becomes the not-found response. Similarity scores are never returned to the caller.
    responsibilities:
      - Question and scope validation
      - The relevance threshold and the not-found decision
      - Building the grounded prompt and defending against prompt injection
      - Assembling and validating citations, and the answer response
    depends_on:
      - component: KnowledgeIndex
        interaction: retrieves the top-K chunks, optionally scoped to document IDs
        style: sync
      - component: ModelGateway
        interaction: embeds the question and generates the answer
        style: sync
      - component: DocumentLibrary
        interaction: confirms that requested document IDs exist
        style: sync
    dependents:
      - component: EvaluationRunner
        interaction: asks the evaluation questions over the REST API
    external_dependencies: []
    entities: []

  - name: ModelGateway
    summary: The only code that talks to LM Studio, for chat and embeddings.
    behaviour: >
      Wraps the Spring AI chat and embedding clients. Before startup it requires that both base URLs are
      explicitly configured and that their hosts are on the allow-list (default localhost, 127.0.0.1,
      host.docker.internal), so it can never fall back to OpenAI's cloud address. It applies separate,
      configurable timeouts to chat and embedding calls. It retries only on connection errors, with capped
      backoff, never on timeouts or slow responses. Unavailability is reported as a typed error, and it offers
      a reachability probe for health. It never logs prompts, chunk text or answers. An ArchUnit rule ensures no
      other component references the Spring AI model client types.
    responsibilities:
      - Chat completion and embedding calls to LM Studio
      - Startup validation of the base-URL host allow-list
      - Per-client timeouts, and retries on connection errors only
      - The LM Studio reachability probe
    depends_on: []
    dependents:
      - component: Ingestion
        interaction: embeds chunk text
      - component: QuestionAnswering
        interaction: embeds questions and generates answers
      - component: Operations
        interaction: probes LM Studio reachability for health
    external_dependencies:
      - name: LM Studio (OpenAI-compatible API, on the host)
        kind: third-party-api
        purpose: local chat model and embedding model; no document data ever leaves the machine
    entities: []

  - name: AccessControl
    summary: Enforces the shared API key on every data endpoint.
    behaviour: >
      Requires the X-API-Key header on every endpoint except health and the API documentation pages
      (Swagger UI and the OpenAPI description). It compares keys in constant time and answers 401 without
      detail. The key comes only from external configuration, and startup fails if it is missing or blank.
      The key is never logged.
    responsibilities:
      - API key authentication and the exemption list
      - The startup check that a key is configured
    depends_on: []
    dependents: []
    external_dependencies: []
    entities: []

  - name: Operations
    summary: Request tracing, health, privacy-safe logging and error responses.
    behaviour: >
      Assigns each request an ID, reusing a well-formed X-Request-Id or generating one. It returns the ID in
      the response header and puts it in every log line. Health reports the database and LM Studio separately
      without exposing configuration values. The central error handler maps failures to JSON with a stable
      code and message (for example 503 LLM_UNAVAILABLE) and never returns a stack trace. Logging conventions
      allow IDs, timings, statuses, chunk IDs and scores, and never document text, chunk text, excerpts,
      questions, answers or the key.
    responsibilities:
      - Request ID propagation
      - Health indicators for the database and LM Studio
      - The central JSON error mapping
      - Logging rules and log-safety tests
    depends_on:
      - component: ModelGateway
        interaction: checks LM Studio reachability
        style: sync
    dependents: []
    external_dependencies:
      - name: PostgreSQL
        kind: database
        purpose: database reachability check for health
    entities: []

  - name: EvaluationRunner
    summary: Runs the evaluation set against a running service and reports quality and latency.
    behaviour: >
      Lives in a separate module that is excluded from the default mvnw verify build and is run on demand.
      Reads the service URL and the API key from the environment. Uploads the committed public sample PDFs
      (a duplicate counts as already present), waits for them to be ready, then asks about 20 answerable and
      about 5 unanswerable questions over the REST API. It checks that each answerable question is answered with
      a citation matching its expected document and page, and that each unanswerable one is declined. It reports
      per-question results, p95 end-to-end latency, and pass or fail against NFR1, NFR3 and NFR4.
    responsibilities:
      - Loading the evaluation cases
      - Driving the live API as a real client
      - Scoring citations and declines, and measuring latency
      - The evaluation report
    depends_on:
      - component: DocumentLibrary
        interaction: uploads sample PDFs and polls status (REST)
        style: sync
      - component: QuestionAnswering
        interaction: asks the evaluation questions (REST)
        style: sync
    dependents: []
    external_dependencies: []
    entities:
      - name: EvaluationCase
        identifier: id
        attributes: [id, question, answerable, expectedFileName, expectedPage]
```

## Component Diagram

```mermaid
graph LR
    DL[DocumentLibrary] -->|async: process document| IN[Ingestion]
    DL -->|store chunks + ready / remove chunks| KI[KnowledgeIndex]
    IN -->|embed chunks| MG[ModelGateway]
    QA[QuestionAnswering] -->|top-K search| KI
    QA -->|embed question, generate answer| MG
    QA -->|check document IDs| DL
    OP[Operations] -->|LM Studio probe| MG
    EV[EvaluationRunner] -->|REST: upload, poll| DL
    EV -->|REST: ask| QA
    AC[AccessControl]
```

Text fallback: DocumentLibrary hands documents to Ingestion and writes chunks through KnowledgeIndex. Ingestion embeds through ModelGateway. QuestionAnswering searches KnowledgeIndex, calls ModelGateway, and checks document IDs with DocumentLibrary. Operations probes ModelGateway. EvaluationRunner calls DocumentLibrary and QuestionAnswering over REST. AccessControl guards every request and calls nothing.

## Component Summary

| Component | Purpose | Depends On | Dependents | Entities Owned |
|---|---|---|---|---|
| DocumentLibrary | Document lifecycle, upload, list and delete | Ingestion, KnowledgeIndex | QuestionAnswering, EvaluationRunner | Document |
| Ingestion | PDF to page-bound, embedded chunks | ModelGateway | DocumentLibrary | — |
| KnowledgeIndex | Chunk and vector storage, filtered search | — | DocumentLibrary, QuestionAnswering | Chunk |
| QuestionAnswering | Grounded answers, citations, not-found | KnowledgeIndex, ModelGateway, DocumentLibrary | EvaluationRunner | — |
| ModelGateway | All LM Studio calls, allow-list, timeouts | — | Ingestion, QuestionAnswering, Operations | — |
| AccessControl | API key on data endpoints | — | — | — |
| Operations | Request IDs, health, errors, log safety | ModelGateway | — | — |
| EvaluationRunner | Live evaluation of quality and latency | DocumentLibrary, QuestionAnswering | — | EvaluationCase |

## Entity Ownership

| Entity | Owning Component | Identifier | Attributes | References |
|---|---|---|---|---|
| Document | DocumentLibrary | id | fileName, contentHash, sizeBytes, status, failureReason, pageCount, uploadedAt, updatedAt | — |
| Chunk | KnowledgeIndex | id | documentId, fileName, pageNumber, chunkIndex, text, embedding, embeddingModel | Document (DocumentLibrary): each Chunk belongs to one Document and is removed with it |
| EvaluationCase | EvaluationRunner | id | question, answerable, expectedFileName, expectedPage | — |

## External Dependencies

| Component | Dependency | Kind | Purpose |
|---|---|---|---|
| DocumentLibrary | PostgreSQL | database | Documents and statuses |
| KnowledgeIndex | PostgreSQL with pgvector ≥ 0.8 | database | Chunks, vectors, HNSW index with iterative scans |
| ModelGateway | LM Studio (OpenAI-compatible, on the host) | third-party-api | Local chat and embedding models |
| Operations | PostgreSQL | database | Health reachability |

## Rationale

| Component | Why it is a separate building block |
|---|---|
| DocumentLibrary | Owns the document's lifecycle and the user-facing library rules (duplicates, delete, recovery). It changes when library behaviour changes |
| Ingestion | A distinct concern (PDF parsing and chunking) with no state. It changes when extraction or chunking strategy changes, and it holds the test-first page-mapping logic |
| KnowledgeIndex | Distinct data ownership (chunks and vectors) and pgvector specifics. It changes when the index or embedding model changes (ADR-001) |
| QuestionAnswering | The core correctness logic (threshold, prompt, citations). It changes when answering quality is tuned, and it holds the test-first citation logic |
| ModelGateway | One audited boundary for confidentiality and resilience (ADR-003) |
| AccessControl | A cross-cutting security policy with its own exemption list (ADR-006) |
| Operations | Cross-cutting observability and error contracts |
| EvaluationRunner | A different lifecycle: it runs on demand against a live stack and is never part of the service runtime or the default build (ADR-005) |

**Alternatives Rejected (decomposition):**

- Ingestion owning the chunks and exposing search: ingestion and search change for different reasons, and the pgvector specifics would leak into two places.
- QuestionAnswering owning the chunks: the write path would depend on the read-side component.
- Two model gateways: the confidentiality guarantee would have to be proven in two places.
- An in-service evaluation endpoint: the evaluation would not measure true client-side latency, and test code would ship in the runtime.

Details are in `decisions.md`.
