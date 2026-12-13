# Functional Specification: u1-skeleton

Implements stories **US1.1, US2.1, US2.2, US4.2, US4.3, US5.6** from `inception/user-stories/stories.md`, per `inception/units-generation/unit-of-work-story-map.md`. Data shapes are in `entities.md` and decision logic in `rules.md`; this file is the source of truth for workflows and state transitions. Boundaries follow `inception/domain-design/components.md` and `inception/contract-design/contract-summary.md`. Requirements are in `inception/requirements-analysis/requirements.md`.

The scope is the walking skeleton: the happy path from upload to a cited answer, plus the startup safety checks. The edge cases belong to later Units: validation, duplicates, failure reasons and retries in u3; threshold, not-found and full citation validation in u2; full access control and error rendering in u4.

## WF1: Startup

1. Load configuration. If either model base URL is missing or blank, stop and name the setting (BR5.1).
2. Check that both base-URL hosts are on the allowed-hosts list, otherwise stop and name the host (BR5.2).
3. Check that the API key is present and not blank, otherwise stop (BR5.3).
4. Apply schema migrations.
5. Embed a fixed probe text through the model gateway. If the vector length differs from the configured embedding dimension, stop and name both sizes (BR5.4).
6. If any stored chunk names a different embedding model than the configured one, stop and name both (BR5.5).
7. Start accepting requests.

## WF2: Upload (US2.1)

1. Receive one file. Compute its content hash and size.
2. Create a Document with status `pending`, storing the file name verbatim as metadata (BR1.1, BR1.2).
3. Hand the document to background processing.
4. Respond at once with the document's ID and status `pending`, plus its location.

## WF3: Background processing (US2.2)

1. Set status `processing` (BR1.3).
2. Extract text page by page. Page *i* (0-based) becomes page number *i*+1 (BR2.1). Record the page count.
3. Chunk each page on its own (BR2.2, BR2.3, BR2.4):
   - If the page has no more than `chunkSize` characters, it becomes one chunk.
   - Otherwise, cut at the last paragraph boundary at or before `chunkSize`, else the last sentence boundary, else a hard cut.
   - Start the next chunk `chunkOverlap` characters before the previous cut, never before the page start.
   - Stop at the page end. The next page starts fresh, with no carried text.
4. Embed all chunk texts through the model gateway.
5. In one transaction (BR3.1):
   - Confirm the document still exists in status `processing`.
   - Store every chunk with its page number, chunk index, file name and the embedding model name (BR3.2).
   - Set status `ready` and the page count (BR1.4).
6. If any step fails, store nothing and set status `failed`. The skeleton uses a generic reason; u3 adds the typed reasons and retries.

## WF4: Status lookup (US2.2)

1. Find the document by ID. If it is unknown, respond not-found (BR1.5).
2. Return its ID, file name, status, page count and upload time.

## WF5: Ask a question (US1.1)

1. Embed the question through the model gateway.
2. Retrieve up to `topK` chunks by similarity. Only ready documents have chunks (BR4.1, BR3.1).
3. Label the chunks `S1..Sn` in retrieval order. Build a prompt with system instructions kept separate from the delimited, labelled chunks (BR4.2).
4. Call the chat model through the model gateway.
5. Scan the answer for `[Sk]` references (BR4.3, BR4.4):
   - Keep the distinct labels in first-reference order.
   - Ignore any label outside `1..n`.
   - For each kept label, build a citation from that chunk's stored metadata: document ID, file name, page number, and the first `excerptLength` characters of its text.
6. Respond with `answered: true`, the answer text, and the citations, with no score (BR4.5).

The skeleton returns its first answers here. u2 adds the threshold, the not-found response and turning no-valid-citation into not-found.

## WF6: Confidentiality boundary (US5.6)

- Every chat and embedding call goes through the model gateway, which is configured only from validated base URLs (BR5.1, BR5.2).
- An automated architecture test fails the build if any other component uses the model client types (BR5.6).

## Document State Machine

```mermaid
stateDiagram-v2
    [*] --> pending: upload accepted (BR1.1)
    pending --> processing: background work starts
    processing --> ready: chunks stored + ready, one transaction (BR3.1)
    pending --> failed: processing cannot start
    processing --> failed: extraction, embedding or storage fails
    ready --> [*]
    failed --> [*]
```

Text fallback: pending moves to processing, then to ready (chunks are stored in the same transaction) or to failed. Ready and failed are final states in the skeleton. Delete and restart recovery arrive in u3.

## Entity-Relationship View (derived from entities.md)

```mermaid
erDiagram
    DOCUMENT ||--o{ CHUNK : "owns (only while ready)"
    DOCUMENT {
        identifier id
        text fileName
        text contentHash
        integer sizeBytes
        enum status
        enum failureReason
        integer pageCount
        timestamp uploadedAt
        timestamp updatedAt
    }
    CHUNK {
        identifier id
        reference documentId
        text fileName
        integer pageNumber
        integer chunkIndex
        text text
        vector embedding
        text embeddingModel
    }
```

## Rules Summary (derived from rules.md)

- **Upload and lifecycle:** BR1.1–BR1.5.
- **Page mapping and chunking (test-first):** BR2.1–BR2.3, plus BR2.4.
- **Atomic storage:** BR3.1–BR3.2.
- **Answering and citations (BR4.3 and BR4.4 test-first):** BR4.1–BR4.5.
- **Startup safety and the confidentiality boundary:** BR5.1–BR5.6.

## Test-First Cases (pinned before implementation)

| Case | Rule | Expected |
|---|---|---|
| A 3-page PDF with distinct text per page | BR2.1, BR2.2 | Every chunk has page 1, 2 or 3, matching its source text |
| Text near the page 3 / page 4 boundary with overlap active | BR2.3 | Two chunks, one page 3 and one page 4. No chunk contains text from both |
| A page shorter than `chunkSize` | BR2.2 | Exactly one chunk for that page |
| A long page with a paragraph break before `chunkSize` | BR2.2 | The cut lands at the paragraph break, and the next chunk overlaps by about 150 characters from the same page |
| An answer citing `[S2]` and `[S2]` again | BR4.3, BR4.4 | One citation, for chunk 2's document and page |
| An answer citing `[S9]` when 5 chunks were supplied | BR4.4 | No citation for S9 |
| An answer citing `[S1]` and `[S3]` from different pages | BR4.3 | Two citations, each with its own page, and excerpts of at most 200 characters |
