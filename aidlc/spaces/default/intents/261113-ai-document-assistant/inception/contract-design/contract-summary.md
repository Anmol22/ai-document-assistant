# Contract Summary

Inputs: `inception/units-generation/unit-of-work.md` and `unit-of-work-dependency.md` (U1–U6 and edges), `inception/domain-design/components.md` (components, entities), `inception/requirements-analysis/requirements.md` (FR/NFR). Decisions: `contract-design-questions.md` Q1–Q3.

## Contracts

| # | Provider Unit | Consumer | Mechanism | Owner |
|---|---|---|---|---|
| C1 | U1 (extended by U2, U3, U4) | External: team members, Swagger UI; U5 evaluation module | Synchronous REST/JSON over HTTP (`/api/v1`) | U1 creates it; each Unit owns the operations it adds |
| C2 | U4 (Operations) | All service Units (U1–U3 throw, U4 renders) | Shared in-process error catalogue → RFC 9457 Problem Details | U4 (Operations component) |
| C3 | U1 (KnowledgeIndex, ModelGateway, DocumentLibrary, Ingestion interfaces) | U2, U3, U4 | In-process Java interfaces per component package | U1. Additions by the extending Unit |
| C4 | U1 (schema baseline) | U3 (adds migrations) | Shared database schema, forward-only migrations | U1 baseline. U3 owns its migrations |
| C5 | External: LM Studio | U1 ModelGateway | Consumed OpenAI-compatible REST (`/v1/chat/completions`, `/v1/embeddings`) | External. ModelGateway owns the adapter |

---

## C1: Public REST API (OpenAPI)

```yaml
openapi: 3.1.0
info:
  title: AI Document Assistant API
  version: 1.0.0
  description: >
    Upload text-based PDFs and ask grounded questions with document-and-page citations.
    All /api/v1 operations require the X-API-Key header. Health and the API documentation
    pages are public. Clients must ignore unknown response fields (additive changes only within v1).
servers:
  - url: http://localhost:8080
security:
  - ApiKey: []
paths:
  /api/v1/documents:
    post:
      operationId: uploadDocument
      summary: Upload one PDF for asynchronous processing (FR1.1-FR1.5)
      requestBody:
        required: true
        content:
          multipart/form-data:
            schema:
              type: object
              required: [file]
              properties:
                file: { type: string, format: binary, description: "PDF, at most the configured limit (default 50 MB)" }
      responses:
        '202':
          description: Accepted; processing starts in the background
          headers:
            Location: { schema: { type: string }, description: "/api/v1/documents/{id}" }
          content:
            application/json: { schema: { $ref: '#/components/schemas/Document' } }
        '400': { $ref: '#/components/responses/Problem' }   # EMPTY_UPLOAD, MISSING_FILE
        '401': { $ref: '#/components/responses/Problem' }   # UNAUTHORIZED
        '409': { $ref: '#/components/responses/Problem' }   # DUPLICATE_DOCUMENT (existingDocumentId extension)
        '413': { $ref: '#/components/responses/Problem' }   # FILE_TOO_LARGE
        '415': { $ref: '#/components/responses/Problem' }   # UNSUPPORTED_MEDIA_TYPE
    get:
      operationId: listDocuments
      summary: List all documents, newest first (FR3.1)
      responses:
        '200':
          description: All documents (the library is bounded at about 50, so there is no pagination in v1)
          content:
            application/json:
              schema: { type: array, items: { $ref: '#/components/schemas/Document' } }
        '401': { $ref: '#/components/responses/Problem' }
  /api/v1/documents/{id}:
    parameters:
      - { name: id, in: path, required: true, schema: { type: string, format: uuid } }
    get:
      operationId: getDocument
      summary: One document's status (FR3.2)
      responses:
        '200': { description: OK, content: { application/json: { schema: { $ref: '#/components/schemas/Document' } } } }
        '401': { $ref: '#/components/responses/Problem' }
        '404': { $ref: '#/components/responses/Problem' }   # DOCUMENT_NOT_FOUND
    delete:
      operationId: deleteDocument
      summary: Delete a document and all its chunks; cancels in-flight processing (FR3.3, FR3.4)
      responses:
        '204': { description: Deleted }
        '401': { $ref: '#/components/responses/Problem' }
        '404': { $ref: '#/components/responses/Problem' }
  /api/v1/questions:
    post:
      operationId: askQuestion
      summary: Ask a question and get a grounded answer with citations, or an honest not-found (FR4)
      requestBody:
        required: true
        content:
          application/json: { schema: { $ref: '#/components/schemas/QuestionRequest' } }
      responses:
        '200':
          description: Answered (answered=true) or not-found (answered=false); both are 200
          content:
            application/json: { schema: { $ref: '#/components/schemas/AnswerResponse' } }
        '400': { $ref: '#/components/responses/Problem' }   # INVALID_QUESTION, UNKNOWN_DOCUMENT_IDS, MALFORMED_REQUEST
        '401': { $ref: '#/components/responses/Problem' }
        '503': { $ref: '#/components/responses/Problem' }   # LLM_UNAVAILABLE
  /actuator/health:
    get:
      operationId: health
      summary: Overall, database and LM Studio health; no configuration values (FR6.1)
      security: []
      responses:
        '200': { description: UP, content: { application/json: { schema: { $ref: '#/components/schemas/Health' } } } }
        '503': { description: DOWN or degraded, content: { application/json: { schema: { $ref: '#/components/schemas/Health' } } } }
  # Public documentation pages (no key, FR8.1): /v3/api-docs and /swagger-ui/index.html
components:
  securitySchemes:
    ApiKey: { type: apiKey, in: header, name: X-API-Key }
  responses:
    Problem:
      description: RFC 9457 Problem Details
      content:
        application/problem+json: { schema: { $ref: '#/components/schemas/Problem' } }
  schemas:
    Document:
      type: object
      required: [id, fileName, status, uploadedAt]
      properties:
        id: { type: string, format: uuid }
        fileName: { type: string, description: "Original name, metadata only" }
        status: { type: string, enum: [pending, processing, ready, failed] }
        pageCount: { type: [integer, "null"] }
        failureReason: { type: [string, "null"], enum: [NO_EXTRACTABLE_TEXT, UNREADABLE_PDF, EMBEDDING_UNAVAILABLE, INTERRUPTED, null] }
        uploadedAt: { type: string, format: date-time }
    QuestionRequest:
      type: object
      required: [question]
      properties:
        question: { type: string, minLength: 1, maxLength: 2000, description: "Not blank" }
        documentIds: { type: array, items: { type: string, format: uuid }, description: "Optional scope" }
    AnswerResponse:
      type: object
      required: [answered, answer, citations]
      properties:
        answered: { type: boolean }
        answer: { type: string, description: "The answer, or the fixed not-found message" }
        citations:
          type: array
          description: "Empty when answered=false; never carries a similarity score"
          items: { $ref: '#/components/schemas/Citation' }
    Citation:
      type: object
      required: [documentId, fileName, page, excerpt]
      properties:
        documentId: { type: string, format: uuid }
        fileName: { type: string }
        page: { type: integer, minimum: 1, description: "Physical page, 1-based" }
        excerpt: { type: string, maxLength: 200 }
    Problem:
      type: object
      required: [type, title, status, code, requestId]
      properties:
        type: { type: string, format: uri }
        title: { type: string }
        status: { type: integer }
        detail: { type: string, description: "Human-readable; NEVER contains document text or question text" }
        instance: { type: string }
        code: { type: string, description: "Stable machine code from the C2 catalogue; clients assert on this" }
        requestId: { type: string }
        existingDocumentId: { type: string, format: uuid, description: "Only on DUPLICATE_DOCUMENT" }
        unknownDocumentIds: { type: array, items: { type: string, format: uuid }, description: "Only on UNKNOWN_DOCUMENT_IDS" }
    Health:
      type: object
      properties:
        status: { type: string, enum: [UP, DOWN, DEGRADED] }
        components:
          type: object
          properties:
            db: { type: object, properties: { status: { type: string } } }
            lmStudio: { type: object, properties: { status: { type: string } } }
```

Cross-cutting headers: every response carries `X-Request-Id`, either echoed from a well-formed incoming value or generated (FR6.2).

---

## C2: Error Catalogue (in-process → Problem Details)

The catalogue is owned by the **Operations** component, built in `u4-access-operations`. Other components throw typed exceptions that carry a catalogue code, and the single `@RestControllerAdvice` renders them as `ProblemDetail`. Until U4 lands, U2 and U3 tests assert the exception type and code directly.

```yaml
error_catalogue:
  - { code: UNAUTHORIZED,           status: 401, thrown_by: AccessControl,      unit: U4 }
  - { code: MALFORMED_REQUEST,      status: 400, thrown_by: Operations,         unit: U4 }
  - { code: MISSING_FILE,           status: 400, thrown_by: DocumentLibrary,    unit: U3 }
  - { code: EMPTY_UPLOAD,           status: 400, thrown_by: DocumentLibrary,    unit: U3 }
  - { code: UNSUPPORTED_MEDIA_TYPE, status: 415, thrown_by: DocumentLibrary,    unit: U3 }
  - { code: FILE_TOO_LARGE,         status: 413, thrown_by: DocumentLibrary,    unit: U3 }
  - { code: DUPLICATE_DOCUMENT,     status: 409, thrown_by: DocumentLibrary,    unit: U3 }
  - { code: DOCUMENT_NOT_FOUND,     status: 404, thrown_by: DocumentLibrary,    unit: U1 }
  - { code: INVALID_QUESTION,       status: 400, thrown_by: QuestionAnswering,  unit: U2 }
  - { code: UNKNOWN_DOCUMENT_IDS,   status: 400, thrown_by: QuestionAnswering,  unit: U2 }
  - { code: LLM_UNAVAILABLE,        status: 503, thrown_by: ModelGateway,       unit: U2 }
  - { code: INTERNAL_ERROR,         status: 500, thrown_by: Operations,         unit: U4 }
rules:
  - The detail and title fields never contain document text, chunk text, excerpts or question text.
  - No stack trace or exception class name ever reaches the caller.
  - Codes are stable within /api/v1. Adding a code is additive; renaming or removing one is breaking.
```

---

## C3: In-Process Component Interfaces

Each component package exposes only these public types. Everything else is package-private, and ArchUnit fails the build on any other cross-package access (Q3). In addition, only `gateway` may reference Spring AI model client types (ADR-003).

```yaml
shared_model:
  package_root: <root>   # e.g. dev.docassistant
  components:
    - package: gateway
      public: [ModelGateway, ModelUnavailableException]
      operations:
        - "List<float[]> embed(List<String> texts)          # connection errors retried, timeouts not"
        - "String chat(String systemPrompt, String userPrompt)"
        - "int probeEmbeddingDimension()                      # one probe embedding at startup"
        - "boolean isReachable()"
    - package: index
      public: [KnowledgeIndex, ChunkToStore, RetrievedChunk]
      operations:
        - "void storeAll(UUID documentId, List<ChunkToStore> chunks)   # joins the caller's transaction"
        - "void removeAll(UUID documentId)                             # joins the caller's transaction"
        - "List<RetrievedChunk> search(float[] query, int topK, Optional<Set<UUID>> documentIds)"
        - "boolean isEmpty()"
      records:
        - "ChunkToStore(String fileName, int page, int chunkIndex, String text, float[] embedding)"
        - "RetrievedChunk(UUID chunkId, UUID documentId, String fileName, int page, String text, double score)"
    - package: ingestion
      public: [Ingestion, IngestionResult]
      operations:
        - "IngestionResult process(byte[] pdf, String fileName)   # stateless, writes nothing"
      records:
        - "IngestionResult = Success(int pageCount, List<ChunkToStore> chunks) | Failure(FailureReason reason)"
    - package: documents
      public: [DocumentLibrary, DocumentView]
      operations:
        - "Set<UUID> existingIds(Set<UUID> ids)"
    - package: answering
      public: [QuestionAnswering]
    - package: operations
      public: [ErrorCode, CatalogueException]   # base type all typed exceptions extend
startup_checks:
  - "ModelGateway: both base URLs set and their hosts on the allow-list, else fail startup"
  - "KnowledgeIndex + ModelGateway: probeEmbeddingDimension() == vector column dimension, else fail startup naming both"
  - "AccessControl: API key configured and not blank, else fail startup"
```

---

## C4: Shared Database Schema

```yaml
shared_schema:
  migrations: forward-only, versioned (U1 baseline; U3 adds its own)
  tables:
    documents:
      owner: DocumentLibrary
      columns: [id uuid pk, file_name text, content_hash char(64), size_bytes bigint,
                status text, failure_reason text null, page_count int null,
                uploaded_at timestamptz, updated_at timestamptz]
      constraints:
        - "partial unique index on content_hash WHERE status IN ('pending','processing','ready')   # atomic duplicate guard (U3)"
    chunks:
      owner: KnowledgeIndex
      columns: [id uuid pk, document_id uuid fk -> documents(id) on delete cascade,
                file_name text, page_number int, chunk_index int, text text,
                embedding vector(<configured dimension>), embedding_model text]
      indexes:
        - "HNSW on embedding (cosine); queries set hnsw.iterative_scan = relaxed_order (pgvector >= 0.8)"
      invariant: "rows exist only for documents with status = ready (written in the same transaction as the ready switch; ADR-002)"
  accepted_coupling: "the chunks.document_id foreign key references the documents table owned by DocumentLibrary"
```

---

## C5: LM Studio (consumed)

```yaml
openapi: 3.1.0
info: { title: LM Studio OpenAI-compatible API (consumed subset), version: external }
servers:
  - url: "{lmStudioBaseUrl}"   # must be on the allow-list; e.g. http://host.docker.internal:1234
paths:
  /v1/embeddings:
    post:
      summary: Embed texts (ModelGateway.embed / probeEmbeddingDimension)
      x-timeout: configurable (embedding timeout)
      x-retry: connection errors only, capped backoff
  /v1/chat/completions:
    post:
      summary: Generate the grounded answer (ModelGateway.chat)
      x-timeout: configurable (chat timeout, sized within the 15 s p95 budget)
      x-retry: connection errors only; never on timeout
  /v1/models:
    get:
      summary: Reachability probe for health (ModelGateway.isReachable)
```

---

## Contract Ownership Rules

- **C1:** U1 owns the base contract. Each Unit owns the operations and fields it adds. Within `/api/v1`, only additive changes are allowed, and clients and the evaluation module ignore unknown fields. Removing or renaming a path, field or enum value requires `/api/v2`.
- **C2:** the Operations component (in U4) owns the code list. A Unit that needs a new code adds it to the catalogue in the same change. Tests and the evaluation module assert on `code`, never on message text.
- **C3:** a component's public interface is owned by the Unit that created it. An extending Unit may add methods. Changing a signature updates every caller in the same change, and ArchUnit keeps internals private.
- **C4:** migrations are forward-only and never edited after merge. Each Unit owns the migrations it adds.
- **C5:** ModelGateway is the only consumer. A change in LM Studio's behaviour is absorbed inside the gateway adapter.

## Open Questions

| Contract | Question | Blocks |
|---|---|---|
| C4 | Exact embedding dimension (depends on the embedding model the owner loads in LM Studio) | U1 (vector column migration) |
| C5 | Default chat and embedding timeout values, to be set from skeleton measurements against the 15 s p95 budget | U1, U2 |
