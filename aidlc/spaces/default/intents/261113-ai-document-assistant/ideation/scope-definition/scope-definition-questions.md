# Scope Definition Questions

Upstream: `ideation/intent-capture/intent-statement.md`, `ideation/feasibility/feasibility-assessment.md`, `ideation/feasibility/constraint-register.md`.

## Q1. [Product owner] Besides upload and ask, which document-management capabilities are must-have in v1? (select all that apply)

Why it matters: a shared library needs some way to see what is in it and to remove outdated documents. Each capability adds endpoints and tests.

A. List the uploaded documents with their status and page count
B. Delete a document together with all of its chunks
C. Detect duplicate uploads of the same file and reject or skip them
D. None: upload and ask are enough for v1
X. Other (please specify)

[Answer]: A, B, C. All three are must-haves. List documents, delete a document together with all its chunks, and reject duplicate uploads by content hash.
**Mode:** chat

## Q2. [Product owner] How should uploading a large PDF behave? (an 800-page PDF may take several minutes to embed; feasibility risk R3)

A. Asynchronous: the upload returns at once with a document ID, and a status endpoint reports processing, ready or failed
B. Synchronous: the upload request waits until the document is searchable, with a documented size limit
C. Synchronous for v1, with asynchronous processing as a Should-have if time allows
D. Not yet decided
X. Other (please specify)

[Answer]: A. Asynchronous. Return a document ID at once, with a status endpoint (pending, processing, ready, failed). If the service restarts mid-ingestion, mark that document as failed so it can be uploaded again.
**Mode:** chat

## Q3. [Product owner] Should an evaluation question set be a v1 deliverable, to show citation correctness and honest "not found"? (intent review finding R-03; feasibility issue I2)

A. Yes, must-have: a small curated set of questions with expected document and page, including unanswerable ones, plus an automated check
B. Should-have: describe the method in the README now, and build the set if time allows
C. No, manual spot checks are enough for v1
D. Not yet decided
X. Other (please specify)

[Answer]: A. Ship a small curated set with an automated check: about 20 questions with expected document and page, plus about 5 unanswerable ones that must be declined. Use the same set to measure the latency target.
**Mode:** chat

## Q4. [Product owner] Which operational basics are must-have in v1? (select all that apply)

A. A health endpoint that reports the database and LM Studio as reachable or not
B. Structured logging that never logs document text or question content
C. Clear error responses when LM Studio is down or a PDF has no extractable text
D. None beyond what Spring Boot gives by default
X. Other (please specify)

[Answer]: A, B, C. Yes to all three. Log request IDs, timings and chunk IDs instead of any document text or questions.
**Mode:** chat

## Q5. [Product owner] What order should the work be built in?

A. Risk-first: prove the end-to-end path (upload one PDF, ask, get a cited answer from LM Studio) first, then harden and add the rest
B. Value-first: the most-used capabilities first
C. Dependency-first: storage and ingestion layers first, then the question path
D. No preference
X. Other (please specify)

[Answer]: A. Risk first. Prove one PDF to one cited answer end to end, then harden.
**Mode:** chat

## Consolidated Summary Confirmation

Does this all look correct before I generate the artifact?

- Document management, all must-have: list documents, delete a document with all its chunks, and reject duplicate uploads by content hash.
- Uploads are asynchronous. The upload returns a document ID at once, and a status endpoint reports pending, processing, ready or failed. A document caught mid-ingestion by a restart is marked failed so it can be uploaded again.
- Evaluation set, must-have: about 20 questions with expected document and page, plus about 5 unanswerable ones that must be declined, with an automated check. The same set measures the 15-second p95 latency target.
- Operations, all must-have: a health endpoint for the database and LM Studio; logs with request IDs, timings and chunk IDs, never document text or questions; clear errors when LM Studio is down or a PDF has no extractable text.
- Build order is risk-first: one PDF to one cited answer end to end, then harden.
- My proposal: the evaluation set runs over a few public sample PDFs committed with the project, since your confidential documents can't be committed.

- Looks correct
- Request changes

[Answer]: Looks correct
