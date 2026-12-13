# Entities: u1-skeleton

Inputs: `inception/domain-design/components.md` (Document, Chunk), `inception/contract-design/contract-summary.md` (C1 schemas, C4 schema), `inception/requirements-analysis/requirements.md`, and this stage's `functional-design-questions.md`.

```yaml
entities:
  - name: Document
    owner: DocumentLibrary
    description: One uploaded PDF and its processing lifecycle.
    attributes:
      - { name: id,            type: identifier,  required: true,  unique: true, constraints: "opaque UUID, assigned on upload" }
      - { name: fileName,      type: text,        required: true,  constraints: "original name as uploaded; metadata only, never used as a path" }
      - { name: contentHash,   type: text,        required: true,  constraints: "SHA-256 of the uploaded bytes, 64 hex characters (duplicate rules arrive in u3)" }
      - { name: sizeBytes,     type: integer,     required: true,  min: 1 }
      - { name: status,        type: enumeration, required: true,  allowed: [pending, processing, ready, failed], default: pending }
      - { name: failureReason, type: enumeration, required: false, allowed: [NO_EXTRACTABLE_TEXT, UNREADABLE_PDF, EMBEDDING_UNAVAILABLE, INTERRUPTED], constraints: "present only when status = failed" }
      - { name: pageCount,     type: integer,     required: false, min: 1, constraints: "set when the PDF has been opened; required when status = ready" }
      - { name: uploadedAt,    type: timestamp,   required: true }
      - { name: updatedAt,     type: timestamp,   required: true }
    constraints:
      - "failureReason is present if and only if status = failed"
      - "pageCount is present when status = ready"
    relationships:
      - { to: Chunk, cardinality: "1 to 0..n", direction: "Document owns its chunks; chunks exist only while status = ready" }

  - name: Chunk
    owner: KnowledgeIndex
    description: A page-bound piece of a ready document's text with its embedding.
    attributes:
      - { name: id,             type: identifier, required: true, unique: true }
      - { name: documentId,     type: reference,  required: true, references: Document.id }
      - { name: fileName,       type: text,       required: true, constraints: "copied from Document for citation building" }
      - { name: pageNumber,     type: integer,    required: true, min: 1, constraints: "physical page, 1-based; exactly one page per chunk" }
      - { name: chunkIndex,     type: integer,    required: true, min: 0, constraints: "order within its page" }
      - { name: text,           type: text,       required: true, constraints: "non-empty; at most about chunkSize characters plus a boundary allowance" }
      - { name: embedding,      type: vector,     required: true, constraints: "length equals the configured embedding dimension" }
      - { name: embeddingModel, type: text,       required: true, constraints: "name of the embedding model that produced the vector" }
    constraints:
      - "(documentId, pageNumber, chunkIndex) is unique"
      - "rows exist only for documents whose status is ready"
    relationships:
      - { to: Document, cardinality: "n to 1", direction: "each Chunk belongs to exactly one Document and is removed with it" }

value_objects:
  - name: PageText
    description: The extracted text of one physical page, produced and consumed inside Ingestion.
    attributes: [pageNumber, text]
  - name: RetrievedChunk
    description: A chunk returned by similarity search, with its score (score is internal only).
    attributes: [chunkId, documentId, fileName, pageNumber, text, score]
  - name: Citation
    description: One supporting source in an answer, built only from a referenced chunk's stored metadata.
    attributes:
      - { name: documentId, type: identifier }
      - { name: fileName,   type: text }
      - { name: page,       type: integer, min: 1 }
      - { name: excerpt,    type: text, max: 200, constraints: "taken from the referenced chunk's own text" }
  - name: Answer
    description: The response to a question.
    attributes:
      - { name: answered,  type: boolean }
      - { name: answer,    type: text }
      - { name: citations, type: "list of Citation", constraints: "never carries a similarity score" }

configuration_values:
  - { name: chunkSize,               default: 1000, unit: characters }
  - { name: chunkOverlap,            default: 150,  unit: characters, constraints: "less than chunkSize" }
  - { name: topK,                    default: 5 }
  - { name: excerptLength,           default: 200,  unit: characters }
  - { name: embeddingDimension,      default: 768,  constraints: "pinned with the embedding model in u1" }
  - { name: embeddingModelName,      required: true }
  - { name: chatModelName,           required: true }
  - { name: chatBaseUrl,             required: true }
  - { name: embeddingBaseUrl,        required: true }
  - { name: allowedModelHosts,       default: [localhost, 127.0.0.1, host.docker.internal] }
  - { name: apiKey,                  required: true, constraints: "secret; never logged or committed" }
```

## Summary

- **Document** (owned by DocumentLibrary) carries the upload's metadata and its lifecycle status.
- **Chunk** (owned by KnowledgeIndex) is always page-bound and exists only for ready documents. It records the embedding model that produced its vector.
- **Value objects** move data between steps. **Citation** and **Answer** form the response; **RetrievedChunk**'s score stays inside the service.
- **Configuration values** are listed with their defaults. Every host-specific value comes from external configuration.
