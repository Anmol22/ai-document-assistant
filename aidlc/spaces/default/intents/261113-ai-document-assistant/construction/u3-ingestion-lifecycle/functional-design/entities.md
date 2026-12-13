# Entities: u3-ingestion-lifecycle

Inputs:

- `inception/units-generation/unit-of-work.md` (U3) and `inception/units-generation/unit-of-work-story-map.md` (US2.3–US2.9, US3.1–US3.3)
- `inception/user-stories/stories.md`
- `inception/requirements-analysis/requirements.md` (FR1–FR3)
- `inception/domain-design/components.md` (DocumentLibrary, Ingestion, KnowledgeIndex, ModelGateway)
- `inception/contract-design/contract-summary.md` (C1 document endpoints, C2 codes, C4 schema)
- the u1 entities this Unit extends (`construction/u1-skeleton/functional-design/entities.md`)
- this stage's `functional-design-questions.md` (Q1–Q5)

`Document` and `Chunk` keep the attributes u1 defined. This Unit adds one database constraint (Q2), one transient file per pending upload (Q1) and the settings below.

```yaml
entities:
  - name: Document
    owner: DocumentLibrary
    description: Unchanged attributes from u1. u3 adds the duplicate constraint and hard deletion.
    attributes:
      - { name: contentHash, type: text, required: true, constraints: "SHA-256 of the uploaded bytes; unique among documents whose status is pending, processing or ready (Q2)" }
      - { name: status,      type: enumeration, required: true, allowed: [pending, processing, ready, failed] }
      - { name: failureReason, type: enumeration, required: false, allowed: [NO_EXTRACTABLE_TEXT, UNREADABLE_PDF, EMBEDDING_UNAVAILABLE, INTERRUPTED] }
    constraints:
      - "active-hash uniqueness: at most one Document per contentHash with status in (pending, processing, ready); failed documents and deleted (removed) rows do not count (FR1.5, Q2)"
      - "deletion removes the row and, in the same transaction, all of its chunks (FR3.3)"
    relationships:
      - { to: Chunk, cardinality: "1 to 0..n", direction: "removed together with the Document" }
      - { to: PendingUpload, cardinality: "1 to 0..1", direction: "exists only while status is pending or processing" }

  - name: PendingUpload
    owner: DocumentLibrary
    description: The accepted PDF bytes waiting for, or being read by, the ingestion worker (Q1).
    attributes:
      - { name: documentId, type: reference, required: true, references: Document.id }
      - { name: path,       type: text,      required: true, constraints: "server-named file (the document id plus a fixed suffix) inside uploadTempDir; never derived from the uploaded file name (FR1.6)" }
    constraints:
      - "deleted when the document reaches ready or failed, or is deleted, and swept at startup"
      - "never stored in the database and never kept across a restart"

  - name: UploadCheck
    owner: DocumentLibrary
    description: The ordered checks an upload passes before anything is stored.
    attributes:
      - { name: present,   type: boolean, required: true, constraints: "a multipart part named file exists" }
      - { name: sizeBytes, type: integer, required: true, min: 1, max: maxUploadSize }
      - { name: signature, type: boolean, required: true, constraints: "the bytes %PDF- appear within the first 1,024 bytes; the declared Content-Type is ignored (Q3)" }

  - name: LibraryEntry
    owner: DocumentLibrary
    description: One row of the document list (contract C1 DocumentResponse).
    attributes:
      - { name: id,            type: identifier, required: true }
      - { name: fileName,      type: text,       required: true }
      - { name: status,        type: enumeration, required: true }
      - { name: pageCount,     type: integer,    required: false }
      - { name: failureReason, type: enumeration, required: false }
      - { name: uploadedAt,    type: timestamp,  required: true, constraints: "list order: newest first, ties broken by id" }

  - name: IngestionSettings
    owner: DocumentLibrary
    description: Configurable values this Unit reads (external configuration, project rule).
    attributes:
      - { name: maxUploadSize,     type: data size, required: true, default: "50MB", constraints: "the framework's multipart file and request limits are derived from it, so the service, not the servlet container, answers 413 (FR1.3, AC2.4.2)" }
      - { name: uploadTempDir,     type: text,      required: true, default: "a directory under the container's temporary directory", constraints: "created at startup; emptied of leftover files at startup" }
      - { name: concurrency,       type: integer,   required: true, default: 1, min: 1, constraints: "unchanged from u1 (FR2.11)" }
      - { name: embeddingRetryProfile, type: enumeration, required: true, allowed: [INGESTION, QUERY], constraints: "not a setting: ingestion always uses INGESTION (connection errors and HTTP 5xx retryable), questions use QUERY (connection errors only); both use the existing MODEL_MAX_RETRIES=2 and 200/400 ms backoff (Q5)" }
```

## Summary

- **Document:** its attributes are unchanged. Two things are new:
  - a database-enforced rule that only one *active* document (`pending`, `processing` or `ready`) may hold a given content hash;
  - deletion that removes the row and its chunks together.

  A failed or deleted document frees its hash, so the same file can be uploaded again (FR1.5, AC2.5.2, AC2.9.2).
- **PendingUpload:** the uploaded bytes wait in a server-named temporary file instead of memory (Q1). The file is deleted on every ending: ready, failed, deleted, or swept at restart.
- **UploadCheck:** the checks an upload passes before anything is stored. A file must be present and non-empty, at most the configured size, and carry the `%PDF-` signature within its first 1 KB. The declared content type is ignored (Q3).
- **LibraryEntry:** the shape of one document in the list, newest first.
- **IngestionSettings:** the size limit (default 50 MB), the temporary directory and the concurrency limit (default 1). Ingestion embedding calls use the gateway's `INGESTION` retry profile: connection errors and HTTP 5xx are retried, never 429 (Q5). The profile reuses the existing retry settings.
