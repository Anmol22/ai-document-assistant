# Business Rules: u1-skeleton

Inputs: `inception/requirements-analysis/requirements.md`, `inception/user-stories/stories.md` (US1.1, US2.1, US2.2, US4.2, US4.3, US5.6), `inception/domain-design/decisions.md`, `inception/contract-design/contract-summary.md`, and this stage's `functional-design-questions.md`. Rules marked **test-first** get failing tests before their implementation (team Testing Posture).

```yaml
rules:
  - id: BR1.1
    statement: An accepted upload creates a Document in status pending and returns its identifier immediately, before any processing.
    category: policy
    applies_to: Document
    trigger: upload request with a file
    logic: "IF a file is received THEN create Document(status=pending) and respond with its id; processing continues in the background"
    violation: n/a
    source: FR1.1, FR2.1
  - id: BR1.2
    statement: The original file name is stored as metadata only and never used to build a filesystem path.
    category: constraint
    applies_to: Document.fileName
    trigger: upload
    logic: "IF a file name contains spaces, non-ASCII characters or path segments THEN store it verbatim as metadata AND write nothing to disk under that name"
    violation: n/a (the name is never interpreted)
    source: FR1.6
  - id: BR1.3
    statement: Document status moves only pending -> processing -> ready, or to failed from pending or processing.
    category: constraint
    applies_to: Document.status
    trigger: every status change
    logic: "IF a transition is not one of pending->processing, processing->ready, pending->failed, processing->failed THEN reject it"
    violation: the transition is refused and logged by document id
    source: FR2.1
  - id: BR1.4
    statement: A ready document records its page count.
    category: constraint
    applies_to: Document.pageCount
    trigger: transition to ready
    logic: "IF status becomes ready THEN pageCount equals the number of physical pages in the PDF"
    violation: the transition is refused
    source: FR2.6
  - id: BR1.5
    statement: Asking for the status of an unknown document identifier yields not-found.
    category: validation
    applies_to: status lookup
    trigger: status request
    logic: "IF no Document has the id THEN respond DOCUMENT_NOT_FOUND"
    violation: not-found response
    source: FR3.2

  - id: BR2.1
    statement: Pages are numbered from 1 in physical order (test-first).
    category: calculation
    applies_to: PageText.pageNumber
    trigger: text extraction
    logic: "FOR the i-th physical page (0-based i) THEN pageNumber = i + 1, regardless of printed page labels"
    violation: n/a
    source: FR2.2
  - id: BR2.2
    statement: Each page's text is split into chunks of about chunkSize characters with chunkOverlap overlap, preferring paragraph then sentence boundaries; a page shorter than chunkSize is one chunk; a chunk never contains text from two pages (test-first).
    category: calculation
    applies_to: Chunk
    trigger: chunking
    logic: "FOR each page independently: IF length <= chunkSize THEN one chunk ELSE split at the last paragraph or sentence boundary at or before chunkSize (hard cut only if none), next chunk starts chunkOverlap characters before the previous end; every chunk carries that page's pageNumber"
    violation: n/a
    source: FR2.3
  - id: BR2.3
    statement: Overlap is taken only from the same page; text near the page-3/page-4 boundary yields one chunk cited as page 3 and a separate chunk cited as page 4, never one chunk claiming both (test-first).
    category: constraint
    applies_to: Chunk
    trigger: chunking of consecutive pages
    logic: "IF a chunk's overlap window would reach past the end of its page THEN stop at the page end; the next page starts its own first chunk with no carried-over text"
    violation: n/a
    source: FR2.3
  - id: BR2.4
    statement: Every chunk text is non-empty after trimming whitespace.
    category: validation
    applies_to: Chunk.text
    trigger: chunking
    logic: "IF a candidate chunk is empty or whitespace-only THEN drop it"
    violation: dropped silently, counted in the ingestion log by document id
    source: FR2.3

  - id: BR3.1
    statement: All of a document's chunks are stored in the same transaction as its switch to ready; before that, none are searchable.
    category: constraint
    applies_to: Chunk, Document.status
    trigger: ingestion success
    logic: "IF ingestion succeeded AND the document still exists in status processing THEN in one transaction store every chunk AND set status ready; ELSE store nothing"
    violation: the transaction rolls back and the document is marked failed
    source: FR2.5
  - id: BR3.2
    statement: Each stored chunk records the name of the embedding model that produced its vector.
    category: constraint
    applies_to: Chunk.embeddingModel
    trigger: chunk storage
    logic: "WHEN storing a chunk THEN embeddingModel = configured embeddingModelName"
    violation: n/a
    source: NFR2, delivery-planning Q3

  - id: BR4.1
    statement: A question retrieves the topK most similar chunks from ready documents.
    category: calculation
    applies_to: question answering
    trigger: question request
    logic: "Embed the question; retrieve up to topK chunks by similarity"
    violation: n/a
    source: FR4.2
  - id: BR4.2
    statement: The prompt keeps system instructions separate and presents each retrieved chunk inside delimiters with a label S1..Sn, instructing the model to answer only from them and cite labels inline like [S2].
    category: policy
    applies_to: prompt
    trigger: answer generation
    logic: "Label chunks in retrieval order S1..Sn; delimit each; instruct citation by label"
    violation: n/a
    source: FR4.6, FR4.7
  - id: BR4.3
    statement: Citations are built only from the chunks whose labels the answer references, using each chunk's stored documentId, fileName, pageNumber and an excerpt of at most excerptLength characters from that chunk (test-first).
    category: calculation
    applies_to: Citation
    trigger: answer received
    logic: "FOR each distinct label [Sk] found in the answer that matches a supplied chunk THEN add Citation(documentId, fileName, page=pageNumber, excerpt=first excerptLength chars of chunk text)"
    violation: n/a
    source: FR4.8
  - id: BR4.4
    statement: In the skeleton, a label that matches no supplied chunk is ignored, and a label referenced more than once yields one citation (test-first; full validation arrives in u2).
    category: validation
    applies_to: Citation
    trigger: answer received
    logic: "IF label k > n or malformed THEN ignore it; IF label repeated THEN cite once, in first-reference order"
    violation: n/a
    source: FR4.8, FR4.9
  - id: BR4.5
    statement: The answer response never includes a similarity score.
    category: constraint
    applies_to: Answer
    trigger: response building
    logic: "Citation carries only documentId, fileName, page, excerpt"
    violation: n/a
    source: FR4.8

  - id: BR5.1
    statement: The service refuses to start unless both the chat and the embedding base URLs are explicitly configured.
    category: validation
    applies_to: startup
    trigger: startup
    logic: "IF chatBaseUrl or embeddingBaseUrl is missing or blank THEN stop with an error naming the missing setting; never fall back to any default address"
    violation: startup fails
    source: FR7.2, FR7.4
  - id: BR5.2
    statement: Both base URLs must point at a host in the allowed-model-hosts list.
    category: authorization
    applies_to: startup
    trigger: startup
    logic: "IF the host of either base URL is not in allowedModelHosts THEN stop with an error naming the host"
    violation: startup fails
    source: FR7.2, NFR2
  - id: BR5.3
    statement: The service refuses to start without a non-blank API key, and data endpoints reject requests without the matching key.
    category: authorization
    applies_to: startup, data endpoints
    trigger: startup; every data request
    logic: "IF apiKey missing or blank THEN stop with an error naming the setting; IF a data request lacks the matching X-API-Key THEN reject as unauthorized"
    violation: startup fails; request rejected
    source: FR5.3, FR5.1
  - id: BR5.4
    statement: At startup, the dimension of a probe embedding from the configured embedding model must equal the stored vector dimension.
    category: validation
    applies_to: startup
    trigger: startup
    logic: "Embed a fixed probe text; IF its length != embeddingDimension THEN stop with an error naming both sizes and pointing to the re-embedding note"
    violation: startup fails
    source: FR7.3
  - id: BR5.5
    statement: At startup, if stored chunks exist and any records a different embedding model than the configured one, the service refuses to start.
    category: validation
    applies_to: startup
    trigger: startup
    logic: "IF any stored chunk's embeddingModel != embeddingModelName THEN stop with an error naming both models and pointing to the re-embedding note"
    violation: startup fails
    source: delivery-planning Q3 (owner's model-swap guard)
  - id: BR5.6
    statement: Only the model gateway makes outbound model calls; no other part of the service may use the model client types.
    category: constraint
    applies_to: codebase
    trigger: build
    logic: "An automated architecture test fails the build IF any code outside the gateway references the model client types"
    violation: build fails
    source: NFR2, FR7.2
```

## Rules Summary

| ID | Rule | Test-first |
|---|---|---|
| BR1.1 | Upload creates a pending Document and returns its ID at once | |
| BR1.2 | The file name is metadata only, never a path | |
| BR1.3 | Only valid status transitions are allowed | |
| BR1.4 | A ready document has a page count | |
| BR1.5 | An unknown ID gives not-found | |
| BR2.1 | Pages are numbered 1..n in physical order | ✓ |
| BR2.2 | Chunks of about 1,000 characters with about 150 overlap, never across pages; a short page is one chunk | ✓ |
| BR2.3 | Overlap stays within a page (page 3/4 boundary case) | ✓ |
| BR2.4 | No empty chunks | |
| BR3.1 | Chunks are stored atomically with the ready switch | |
| BR3.2 | Each chunk records its embedding model | |
| BR4.1 | Top-K retrieval from ready documents | |
| BR4.2 | Labelled, delimited prompt `[S1]..[Sn]` | |
| BR4.3 | Citations come only from referenced labels' metadata | ✓ |
| BR4.4 | Unknown labels are ignored and duplicates merged (skeleton) | ✓ |
| BR4.5 | No score in the response | |
| BR5.1 | Both base URLs are required | |
| BR5.2 | Base-URL hosts must be on the allow-list | |
| BR5.3 | The API key is required at startup and on data endpoints | |
| BR5.4 | The probe embedding dimension equals the column dimension | |
| BR5.5 | The configured embedding model equals the stored chunks' model | |
| BR5.6 | Only the gateway uses model clients (architecture test) | |
