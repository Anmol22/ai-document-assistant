# Functional Design Questions: u2-grounded-answering

Inputs: `inception/units-generation/unit-of-work.md` (U2), `unit-of-work-story-map.md` (US1.2–US1.8), `inception/user-stories/stories.md`, `inception/requirements-analysis/requirements.md` (FR4.1–FR4.13, FR6.4, NFR12), `inception/domain-design/components.md`, `inception/contract-design/contract-summary.md` (C1, C2, C3), and the u1 design this Unit extends (`construction/u1-skeleton/functional-design/`).

The requirements already settle most of this Unit. These questions cover the gaps that the correctness-first answer logic needs before its tests are written.

## Q1. [Architect] What default relevance threshold should a chunk meet to be used?

Why it matters: chunks below the threshold are dropped, and with none left the service answers "not found" without calling the model (FR4.5). Too high and real answers are declined; too low and weak chunks reach the model. The score is cosine similarity (1 = identical). With `nomic-embed-text-v1.5`, related passages usually score about 0.55–0.8 and unrelated text about 0.3–0.5.

A. 0.55 by default, configurable, and recalibrated from the evaluation run (U5) before release (recommended)
B. 0.50, more permissive: rely on the model and citation validation to decline
C. 0.65, stricter: decline more often
D. No threshold: always call the model
X. Other (please specify)

[Answer]: A. 0.55 default, configurable, recalibrated from the evaluation run before release: approved.
**Mode:** chat

## Q2. [Architect] How does the service recognise that the model declined?

Why it matters: a decline must become the fixed not-found response, with none of the model's text (FR4.10, AC1.2.3). A 7B model phrases declines in many ways, so matching free text is unreliable.

A. The prompt tells the model to reply with exactly `NOT_FOUND` when the sources do not contain the answer. A reply that contains `NOT_FOUND`, or that has no valid citation label, becomes the not-found response (recommended)
B. Rely only on citations: a reply with no valid label is a decline
C. Match common decline phrases ("the documents do not contain", "I don't know")
X. Other (please specify)

[Answer]: A. Exact NOT_FOUND token, or no valid [Sn] label, maps to the fixed not-found response with none of the model's text: approved.
**Mode:** chat

## Q3. [Architect] When an answer cites some valid and some invalid labels, what happens to the invalid label markers in the answer text?

Why it matters: invalid labels never produce citations (FR4.9), but the answer text the user reads may still show them, for example `[S9]` when only five sources were supplied.

A. Remove invalid markers from the answer text, keep valid ones, and log the count of removed labels by request (recommended)
B. Leave the answer text exactly as the model wrote it
C. Treat any invalid label as a failed answer and return not-found
X. Other (please specify)

[Answer]: A. Strip invalid labels (e.g. [S9] when 5 sources given), keep valid markers, log only the count: approved.
**Mode:** chat

## Q4. [Architect] How should the `documentIds` filter treat edge cases?

Why it matters: the filter restricts retrieval (FR4.2, FR4.4), and its corner cases need fixed behaviour.

A. An empty list `[]` is rejected as `INVALID_QUESTION` (say "omit the field to search everything"); duplicate IDs are merged; at most 100 IDs per request; a filter whose documents are all not `ready` gives the "no searchable documents" response (recommended)
B. An empty list means "search everything"; otherwise as A
C. No size limit; otherwise as A
X. Other (please specify)

[Answer]: A. [] rejected with "omit the field to search everything", duplicates merged, max 100 IDs, all-still-processing returns "no searchable documents": approved.
**Mode:** chat

## Q5. [Architect] Which failures during a question map to `503 LLM_UNAVAILABLE`?

Why it matters: a question makes two model calls, embedding the question and the chat answer (FR6.4, NFR12, US1.8).

A. Both: LM Studio unreachable, connection failure after the retries, or a timeout on either the question embedding or the chat call, all give `503 LLM_UNAVAILABLE`. An empty library or an unknown document ID is checked first, so those answers still work while LM Studio is down (recommended)
B. Only chat failures give `503`; an embedding failure gives `500 INTERNAL_ERROR`
X. Other (please specify)

[Answer]: A. 503 LLM_UNAVAILABLE on any failure of either model call (embedding or chat), whether unreachable, failed after retries, or timed out: approved.
**Mode:** chat

## Q6. [Product] Which "not found" answers must still work while LM Studio is down?

Why it matters: the stories conflict. The story about LM Studio being down (US1.8, AC1.8.3) says the not-found path "needs no model call" and must work while LM Studio is down, pointing to the below-threshold case (AC1.2.1). But that case still has to embed the question through LM Studio to score the chunks; only the chat call is skipped. Embeddings and chat both run in LM Studio, so the below-threshold case cannot work while it is down.

A. Read AC1.8.3 as covering the answers that need no model at all: the empty-library response (AC1.5.1) and the unknown-document-ID error (AC1.4.3). A below-threshold question with LM Studio down gets `503 LLM_UNAVAILABLE`. Record this clarification in the design (recommended)
B. Keep AC1.8.3 literal: add a separate embedding source that works without LM Studio (out of scope, contradicts the local-model constraint)
X. Other (please specify)

[Answer]: A. AC1.8.3 covers only the no-model paths (empty library, unknown/not-ready document IDs). A below-threshold question with LM Studio down returns 503, not "not found", because it can't embed the question to check: approved, this is the honest behaviour.
**Mode:** chat
