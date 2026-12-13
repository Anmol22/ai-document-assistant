# Entities: u2-grounded-answering

Inputs: `inception/units-generation/unit-of-work.md` (U2), `inception/units-generation/unit-of-work-story-map.md` (US1.2–US1.8), `inception/user-stories/stories.md`, `inception/requirements-analysis/requirements.md` (FR4.1–FR4.13, FR6.4, NFR12), `inception/domain-design/components.md` (QuestionAnswering, KnowledgeIndex, ModelGateway, DocumentLibrary), `inception/contract-design/contract-summary.md` (C1 `QuestionRequest`/`AnswerResponse`, C2 codes, C3 interfaces), the u1 entities this Unit extends (`construction/u1-skeleton/functional-design/entities.md`), and this stage's `functional-design-questions.md` (Q1–Q6).

This Unit adds **no persisted entity** and no schema change (unit-of-work: "owns no persistence changes except search queries"). `Document` and `Chunk` stay as u1 defined them. Everything below is an in-memory value that lives for one question.

```yaml
entities:
  - name: Question
    owner: QuestionAnswering
    description: One validated question request (contract C1 QuestionRequest).
    attributes:
      - { name: text,        type: text,              required: true,  min: 1, max: 2000, constraints: "not blank after trimming; length counted in characters before trimming; never logged" }
      - { name: documentIds, type: set of identifier, required: false, constraints: "absent = search every ready document; when present: 1..maxDocumentIds distinct values after merging duplicates; an empty list is invalid" }
    constraints:
      - "documentIds, when present, is never empty"

  - name: RetrievalScope
    owner: QuestionAnswering
    description: The set of documents a question may search, resolved before any model call.
    attributes:
      - { name: kind,             type: enumeration,       required: true, allowed: [WHOLE_LIBRARY, SELECTED_DOCUMENTS] }
      - { name: searchableIds,    type: set of identifier, required: true, constraints: "documents in scope whose status is ready at resolution time" }
      - { name: hasSearchable,    type: boolean,           required: true, constraints: "false when no document in scope is ready" }
    relationships:
      - { to: Document, cardinality: "0..n", direction: "reads Document.status through DocumentLibrary; never writes" }

  - name: Source
    owner: QuestionAnswering
    description: A retrieved chunk that met the relevance threshold, with the label it carries in the prompt.
    attributes:
      - { name: label,      type: text,       required: true, unique: true, constraints: "S1..Sn in descending similarity order; n <= topK" }
      - { name: chunkId,    type: reference,  required: true, references: Chunk.id }
      - { name: documentId, type: reference,  required: true, references: Document.id }
      - { name: fileName,   type: text,       required: true }
      - { name: page,       type: integer,    required: true, min: 1 }
      - { name: text,       type: text,       required: true, constraints: "chunk text; sent to the model inside delimiters; never logged" }
      - { name: score,      type: decimal,    required: true, min: 0, max: 1, constraints: ">= relevanceThreshold; logged with chunkId only; never returned to the caller" }

  - name: ModelReply
    owner: QuestionAnswering
    description: The chat model's raw text and what the service reads from it.
    attributes:
      - { name: rawText,        type: text,          required: true,  constraints: "never logged; never returned when the outcome is not-found" }
      - { name: declined,       type: boolean,       required: true,  constraints: "true when rawText contains the decline token NOT_FOUND" }
      - { name: referencedLabels, type: list of text, required: true, constraints: "every S<k> found inside square brackets, in first-reference order, duplicates removed" }
      - { name: validLabels,    type: list of text,  required: true,  constraints: "referencedLabels that name a supplied Source" }
      - { name: invalidLabelCount, type: integer,    required: true,  min: 0, constraints: "logged as a count only" }

  - name: Answer
    owner: QuestionAnswering
    description: The response for one question (contract C1 AnswerResponse).
    attributes:
      - { name: answered,  type: boolean,          required: true }
      - { name: answer,    type: text,             required: true, constraints: "answered=true: model text with invalid markers removed; answered=false: one of the fixed NotFoundKind messages" }
      - { name: citations, type: list of Citation, required: true, constraints: "empty when answered=false; at least one when answered=true" }
      - { name: outcome,   type: enumeration,      required: true, allowed: [ANSWERED, NOT_IN_DOCUMENTS, NO_SEARCHABLE_DOCUMENTS], constraints: "internal; logged, not serialised" }

  - name: Citation
    owner: QuestionAnswering
    description: Unchanged from u1 (BR4.3, BR4.5); built only from a valid label's Source.
    attributes:
      - { name: documentId, type: identifier, required: true }
      - { name: fileName,   type: text,       required: true }
      - { name: page,       type: integer,    required: true, min: 1 }
      - { name: excerpt,    type: text,       required: true, max: 200, constraints: "first excerptLength characters of the chunk text" }

  - name: NotFoundKind
    owner: QuestionAnswering
    description: The two fixed not-found messages (FR4.11, FR4.12).
    attributes:
      - { name: NOT_IN_DOCUMENTS,        type: text, required: true, constraints: "\"The documents do not contain an answer to this question.\"" }
      - { name: NO_SEARCHABLE_DOCUMENTS, type: text, required: true, constraints: "\"No documents are ready to search yet. Upload a PDF or wait until processing finishes.\"" }

  - name: AnsweringSettings
    owner: QuestionAnswering
    description: Configurable values this Unit reads (all external configuration, project rule).
    attributes:
      - { name: topK,               type: integer, required: true, default: 5,    min: 1, max: 20 }
      - { name: relevanceThreshold, type: decimal, required: true, default: 0.55, min: 0, max: 1, constraints: "cosine similarity; recalibrated from the evaluation run (U5) before release (Q1)" }
      - { name: maxQuestionLength,  type: integer, required: true, default: 2000, constraints: "fixed by contract C1; not lowered by configuration" }
      - { name: maxDocumentIds,     type: integer, required: true, default: 100,  min: 1 }
      - { name: excerptLength,      type: integer, required: true, default: 200,  min: 1 }
      - { name: declineToken,       type: text,    required: true, default: "NOT_FOUND", constraints: "fixed in the prompt; not configurable" }
```

## Summary

- **No new stored data.** `Document` and `Chunk` are unchanged from u1. This Unit only reads `Document.status` (through DocumentLibrary) and searches chunks (through KnowledgeIndex).
- **Question** carries the validated request: the text (1–2,000 characters, not blank) and an optional, never-empty set of up to 100 document IDs (Q4).
- **RetrievalScope** settles, before any model call, whether anything is searchable. That is what lets the empty-library and unknown-ID answers work while LM Studio is down (Q6).
- **Source** is a retrieved chunk that passed the relevance threshold (default 0.55, Q1), labelled `S1..Sn`.
- **ModelReply** records what the service reads from the model's text: the `NOT_FOUND` decline token (Q2), and which labels are valid or invalid (Q3).
- **Answer** and **Citation** are the C1 response shapes. `outcome` and the two fixed **NotFoundKind** messages separate "the documents don't say" from "nothing is searchable".
