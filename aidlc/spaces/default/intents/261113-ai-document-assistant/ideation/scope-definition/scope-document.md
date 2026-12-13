# Scope Document: AI Document Assistant (v1)

Inputs: `ideation/intent-capture/intent-statement.md` (problem, customer, success metrics, v1 boundary), `ideation/feasibility/feasibility-assessment.md` (viability, risks R1–R8), `ideation/feasibility/constraint-register.md` (C-01 to C-34). Answers: `scope-definition-questions.md` (Q1–Q5).

## Minimum Viable Scope

A REST service that lets one internal team build a shared library of text-based PDFs and ask questions about it. Every answer is grounded in the documents, cites the source document and page, and is declined honestly when the documents don't contain the answer. Everything runs locally: LM Studio serves the model and embeddings, and PostgreSQL with pgvector holds the library. It is packaged with Docker for the owner's laptop and can move to a shared host later through configuration only (intent statement; C-01, C-11 to C-13, C-16).

## In Scope

| Area | What v1 includes | Source |
|---|---|---|
| Upload | Upload a text-based PDF over REST. The call returns a document ID at once, and processing is asynchronous | Initial description; Q2 |
| Ingestion lifecycle | A status endpoint reporting `pending`, `processing`, `ready` or `failed`. A document caught mid-ingestion by a restart is marked `failed` so it can be uploaded again | Q2 |
| Processing | Page-aware text extraction, chunking, local embedding through LM Studio, persistent storage in pgvector | Initial description; C-12, C-13 |
| Document management | List documents (status, page count); delete a document with all its chunks; reject duplicate uploads by content hash | Q1 |
| Question answering | Natural-language question over REST. Retrieve the most relevant chunks, generate an answer with the local LLM, return citations (document and page) for each supporting chunk | Initial description; C-17 |
| Honest "not found" | When the documents don't contain the answer, the response says so instead of answering | Intent Q3 |
| Access control | A simple shared API key on every endpoint except health | Intent Q1; C-03 |
| Operations | A health endpoint for the database and LM Studio; logs with request IDs, timings and chunk IDs, never document text or questions; clear errors when LM Studio is unavailable or a PDF has no extractable text | Q4 |
| Evaluation | A curated set of about 20 questions with expected document and page, plus about 5 unanswerable ones, run by an automated check. The same run measures the 15 s p95 latency target (C-21) | Q3 |
| Delivery | Unit tests, a README with architecture decisions, a Docker setup (service plus PostgreSQL; LM Studio on the host) | Initial description; C-34 |

## Out of Scope (Won't Have in v1)

| Item | Source |
|---|---|
| Web user interface | Intent Q7; C-15 |
| OCR for scanned PDFs; non-PDF formats | Intent Q7; C-14 |
| Conversation memory across questions | Intent Q7; C-15 |
| Streaming responses | Intent Q7; C-15 |
| Per-user accounts or per-user document separation (one shared library, one shared key) | Intent Q1 |
| Any third-party or cloud AI API, including as a fallback | C-01 |
| Availability or failover targets (single-laptop deployment) | C-33 |

## Sequencing

The build order is risk-first (Q5). The first increment proves the riskiest path end to end: one PDF, uploaded and processed through LM Studio and pgvector, answers a question with a correct document-and-page citation. Hardening and the remaining capabilities follow. This front-loads the main feasibility risks: answer quality (R1), latency (R2), container-to-host networking (R5) and endpoint compatibility (A5).

## Timeline Check

There is no fixed deadline (C-31), so no capability is tied to a date and there is no scope-versus-timeline conflict.

## Assumptions & Open Questions

- [assumption] The evaluation set runs over a few public sample PDFs committed with the project, because the team's confidential documents cannot be committed (confirmed in the Q&A summary).
