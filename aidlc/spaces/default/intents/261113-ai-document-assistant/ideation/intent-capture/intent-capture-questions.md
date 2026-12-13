# Intent Capture Questions

## Sources

- [desc] Initial description: "Build an AI document assistant in Java 17 and Spring Boot using Spring AI. Users upload PDF documents via a REST API. The service extracts text, splits it into chunks, generates embeddings, and stores them in a vector store. Users ask natural-language questions via a REST endpoint; the service retrieves the most relevant chunks, generates an answer with a local LLM served by LM Studio through its OpenAI-compatible API, and returns the answer with citations showing the source document and page for each supporting chunk. Include unit tests, a README with architecture decisions, and a Docker setup. Keep it simple and production-quality."
- [scope] Workflow-selected scope: `mvp`.

## Q1. [Product owner] Who will use this assistant?

Why it matters: it decides how much attention goes to sharing, access control and hosting.

A. Individual developers or analysts running it on their own machine
B. One internal team sharing a single deployment
C. External customers using a hosted service
D. Not yet defined
X. Other (please specify)

[Answer]: B. One internal team sharing a single deployment. Documents are a shared library, the service runs in Docker on a shared host, and access is protected by a simple API key.
**Mode:** chat

## Q2. [Product owner] What pain does this solve for them?

Why it matters: it sets what "good" looks like for answers and for where the data may live.

A. Finding specific answers inside long PDFs takes too long
B. Documents are private and must not leave the local machine or network
C. Both of the above
D. Not yet defined
X. Other (please specify)

[Answer]: C. Both. The team wastes time hunting for answers in long PDFs, and the documents are confidential, so they cannot be sent to a third-party LLM API. A locally hosted LLM keeps everything on our own infrastructure.
**Mode:** chat

## Q3. [Product owner] How will you judge that the first version works?

Why it matters: success measures become the acceptance checks for later stages.

A. Answers cite the correct document and page for the supporting text on a set of test questions
B. A typical PDF is ingested and searchable within a target time you will name later
C. Both of the above
D. Not yet defined
X. Other (please specify)

[Answer]: X. Correctness first: every answer must cite the right document and page, and must say so honestly when the documents do not contain the answer. Speed matters second; a few seconds per answer is acceptable.
**Mode:** chat

## Q4. [Product owner] What is the trigger for building this now?

Why it matters: it frames priority and how much polish the first version needs.

A. A need to keep document Q&A fully private by using a local model
B. An opportunity or learning project, such as a reference implementation of Spring AI retrieval
C. Demand from an internal team
D. Not identified
X. Other (please specify)

[Answer]: X. Primarily a reference implementation of production-quality RAG with citations, driven by the privacy need to keep confidential documents on local infrastructure.
**Mode:** chat

## Q5. [Product owner] Who decides scope and priority, and who else has a say?

Why it matters: it tells me whose approval counts at each stage.

A. You alone decide
B. You decide, with input from an engineering lead or reviewer
C. A product owner decides, with engineering input
D. Not yet defined
X. Other (please specify)

[Answer]: A. I alone decide scope and priority as the developer and owner of this project.
**Mode:** chat

## Q6. [Product owner] Is there any reporting or communication cadence beyond stage approvals?

A. No, stage approvals are enough
B. A short written summary at the end
C. A regular status update to named stakeholders
D. Not applicable
X. Other (please specify)

[Answer]: A. Stage approval is enough. Keep summaries short and only at the approval gates.
**Mode:** chat

## Q7. [Product owner] What should this first version leave out? (select all that apply)

Why it matters: it keeps the first version simple, as you asked.

A. Authentication and multi-user separation of documents
B. A web user interface, and scanned-PDF text recognition (OCR) or non-PDF formats
C. Conversation memory across questions and streaming answers
D. Nothing specific, the description is the boundary
X. Other (please specify)

[Answer]: B, C. Web UI, OCR, non-PDF formats (v1 handles text-based PDFs only), conversation memory and streaming responses. Access protection by a simple shared API key stays in scope (see Q1).
**Mode:** chat

## Consolidated Summary Confirmation

Does this all look correct before I generate the artifact?

- Users: one internal team sharing a single Docker deployment on a shared host; documents form one shared library; access protected by a simple API key.
- Pain: time wasted hunting answers in long PDFs, and confidential documents that cannot go to a third-party LLM API; a local LLM keeps everything on your infrastructure.
- Success: correctness first, with every answer citing the right document and page and saying honestly when the documents lack the answer; speed second, a few seconds per answer is acceptable.
- Trigger: a reference implementation of production-quality RAG with citations, driven by the privacy need.
- Decisions: you alone decide scope and priority, as developer and owner.
- Reporting: stage approvals only, with short summaries at the gates.
- Out of v1: web UI, OCR, non-PDF formats (text-based PDFs only), conversation memory, streaming responses.

- Looks correct
- Request changes

[Answer]: Looks correct
