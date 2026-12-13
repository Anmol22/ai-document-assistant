# Requirements: AI Document Assistant (v1)

**Sources:** `ideation/intent-capture/intent-statement.md` (problem, customer, success metrics); `ideation/scope-definition/scope-document.md` and `intent-backlog.md` (in/out scope, IB-01..IB-09); `ideation/feasibility/constraint-register.md` and `raid-log.md` (C-xx, R-x); `inception/practices-discovery/team-practices.md` and the affirmed rules in `memory/project.md`; answers in `requirements-analysis-questions.md` (RA-Q1..Q5). Each requirement names its origin.

## Intent Analysis

- **Request type:** a new greenfield service, multi-component (ingestion, retrieval, answering, document management, security, operations), at standard complexity.
- **Goal:** one internal team gets fast, trustworthy answers from a shared library of confidential PDFs without any content leaving their infrastructure. The service is also a reference implementation of production-quality RAG with citations (intent statement).
- **What "good" means:** correctness first. Every answer cites the right document and page, and the service declines honestly when the documents don't contain the answer. Speed comes second: p95 ≤ 15 s on the reference laptop.

## Functional Requirements

### FR1 Document upload (IB-01, IB-03, IB-04)

- **FR1.1** `POST /api/v1/documents` accepts one PDF as multipart form data and returns `202 Accepted` with the new document's ID and status `pending`. It does not wait for processing. *(Scope Q2)*
- **FR1.2** An upload that is not a PDF, checked by content type and the `%PDF-` file signature, is rejected with `415`, and nothing is stored.
- **FR1.3** An upload larger than the configured maximum (default **50 MB**) is rejected with `413` and a message naming the limit. Spring Boot's multipart file and request limits are configured to match, never left at the 1 MB / 10 MB defaults. *(RA-Q1)*
- **FR1.4** An empty upload (0 bytes) or a request without a file is rejected with `400`.
- **FR1.5** Duplicates are detected by the SHA-256 hash of the file's bytes. If a document with the same hash exists with status `pending`, `processing` or `ready`, the upload is rejected with `409` and the existing document's ID. If the earlier upload `failed` or was deleted, the new upload is accepted. *(Scope Q1, Q2)*
- **FR1.6** The original file name is kept as metadata (for citations) but never used as a filesystem path.

### FR2 Ingestion (IB-01, IB-03)

- **FR2.1** Processing is asynchronous. Status moves `pending` → `processing` → `ready`, or to `failed` from either of the first two. *(Scope Q2)*
- **FR2.2** Text is extracted per page. Pages are numbered from 1 in physical page order, as a PDF viewer shows them, which is not necessarily the printed page label. *(C-17; derived for citation correctness)*
- **FR2.3** Every chunk belongs to exactly one page and carries its document ID, file name, page number and chunk index. A chunk never spans two pages, so every citation can name a single page. *(C-17; test-first logic per team Testing Posture)*
- **FR2.4** Chunks are embedded with the configured LM Studio embedding model and stored in PostgreSQL with pgvector. *(C-12, C-13)*
- **FR2.5** Chunks become searchable only when their document reaches `ready`. An ingestion that fails leaves no searchable chunks behind (all or nothing).
- **FR2.6** The page count is recorded for every document whose PDF could be opened.
- **FR2.7** A PDF with no extractable text on any page ends as `failed` with reason `NO_EXTRACTABLE_TEXT`. Pages without text inside an otherwise text-bearing PDF are skipped. *(Scope Q4; C-14: no OCR)*
- **FR2.8** A password-protected, corrupt or unreadable PDF ends as `failed` with reason `UNREADABLE_PDF`.
- **FR2.9** If LM Studio is unreachable or returns an error during embedding, ingestion retries a bounded number of times with backoff, then ends as `failed` with reason `EMBEDDING_UNAVAILABLE`.
- **FR2.10** On startup, every document still `pending` or `processing` is marked `failed` with reason `INTERRUPTED`, and any partial chunks are removed, so it can be uploaded again. *(Scope Q2)*
- **FR2.11** Ingestion work is bounded by a configurable concurrency limit (default 1 document at a time). Further uploads wait as `pending`.

### FR3 Document management (IB-04)

- **FR3.1** `GET /api/v1/documents` lists all documents, newest first. Each entry has ID, file name, status, page count, failure reason (if any) and upload time. An empty library returns an empty list, not an error. *(Scope Q1)*
- **FR3.2** `GET /api/v1/documents/{id}` returns one document's status entry. An unknown ID returns `404`.
- **FR3.3** `DELETE /api/v1/documents/{id}` removes the document and all of its chunks and returns `204`. An unknown ID returns `404`. *(Scope Q1)*
- **FR3.4** Deleting a document that is `pending` or `processing` cancels its ingestion and removes it. No chunk of it becomes searchable afterwards.

### FR4 Question answering (IB-01, IB-02)

- **FR4.1** `POST /api/v1/questions` accepts a JSON body with `question` (required, not blank, at most 2,000 characters) and an optional `documentIds` list. An invalid body returns `400`, naming the field.
- **FR4.2** The question is embedded and the top *K* chunks (configurable, default 5) are retrieved from `ready` documents only. When `documentIds` is given, retrieval is restricted to those documents as a metadata filter. *(RA-Q2)*
- **FR4.3** Filtered retrieval uses pgvector's iterative index scans (pgvector ≥ 0.8), so a narrow filter still returns up to *K* matching chunks instead of silently returning fewer. *(RA-Q2)*
- **FR4.4** A `documentIds` entry that does not exist returns `400`, listing the unknown IDs. Existing documents that are not `ready` are simply not searched.
- **FR4.5** Only chunks whose similarity meets a configurable relevance threshold are used. If none qualify, the service returns a **not-found response** without calling the chat model. *(Intent Q3; R1)*
- **FR4.6** Otherwise the chat model is called with only the qualifying chunks, each clearly delimited and labelled. It is instructed to answer only from them, to reference the labels it relies on, and to decline when they do not contain the answer.
- **FR4.7** Text from documents is treated as data. Instructions inside a document cannot change the system instructions, the output format or the citation rules. *(Corner checklist: untrusted content)*
- **FR4.8** Citations are built from retrieval metadata, never from text the model invents. Each citation has `documentId`, `fileName`, `page` and an `excerpt` of the supporting chunk of at most about 200 characters. The response carries no similarity score. *(C-17; RA-Q3)*
- **FR4.9** The response cites only chunks the answer actually references. A reference to a label that was not supplied is discarded. An answer left with no valid citation is not returned as an answer: the service returns the not-found response instead. *(Intent Q3: correctness first)*
- **FR4.10** When the model declines, the service returns the not-found response.
- **FR4.11** The response body is `{ "answered": true|false, "answer": "...", "citations": [...] }`. The not-found response has `answered: false`, a fixed explanatory message that the documents do not contain the answer, and an empty citation list.
- **FR4.12** If no documents are `ready`, the service returns the not-found response with a message saying the library has no searchable documents.
- **FR4.13** Questions and answers in any language the configured models support are accepted. Only English is tested. *(RA-Q4)*

### FR5 Access control (IB-05)

- **FR5.1** Every endpoint requires a valid API key in the `X-API-Key` header, except the health endpoint and the API documentation pages (FR8). A missing or wrong key returns `401` with no detail about which part failed. *(Intent Q1; project rule, amended by RA-Q5)*
- **FR5.2** The key is compared in constant time.
- **FR5.3** The key comes only from external configuration. The application refuses to start if it is missing or blank. *(Project rule: never commit secrets)*

### FR6 Operations (IB-06)

- **FR6.1** An unauthenticated health endpoint reports the overall status and, separately, whether the database and LM Studio are reachable. It reveals no configuration values. *(Scope Q4)*
- **FR6.2** Every request gets a request ID: the caller's `X-Request-Id` if present and well-formed, otherwise a generated one. It is returned in the response header and appears in every log line for the request.
- **FR6.3** Logs record request IDs, document IDs, chunk IDs, similarity scores, timings and status changes. They **never** record document text, chunk text, excerpts, questions, answers or the API key. *(Project rule; RA-Q3)*
- **FR6.4** Errors are returned as JSON with a stable error code and a human-readable message, through one central handler. When LM Studio is unreachable during a question, the service returns `503` with code `LLM_UNAVAILABLE`. No stack trace reaches the caller.

### FR7 Configuration and startup safety (IB-08)

- **FR7.1** Every host-specific setting is external configuration: LM Studio chat and embedding base URLs and model names, database connection, API key, upload limit, top *K*, relevance threshold, ingestion concurrency, and the allowed LM Studio hosts. A committed `.env.example` documents each one with placeholder values. *(Project rule; C-16)*
- **FR7.2** The application refuses to start unless both the chat and embedding base URLs are explicitly set and their hosts are in the allow-list (default `localhost`, `127.0.0.1`, `host.docker.internal`; extendable by configuration). The OpenAI client can never fall back to OpenAI's cloud address. *(Project rule)*
- **FR7.3** At startup the service checks that the embedding model's vector dimension matches the pgvector column. A mismatch stops startup with an error naming both sizes. *(Team Walking Skeleton: integration points break first; R6)*
- **FR7.4** A missing or invalid setting stops startup with an error naming the key and the expected form.

### FR8 API documentation (RA-Q5)

- **FR8.1** The service publishes an OpenAPI description and a Swagger UI page through springdoc. Both load in a browser without the API key.
- **FR8.2** Swagger UI lets the user enter the API key once. Every data call made from it is still authenticated under FR5.1.

### FR9 Evaluation (IB-07)

- **FR9.1** The repository includes a few public sample PDFs and an evaluation set: about 20 answerable questions, each with its expected document and page, and about 5 unanswerable questions that must be declined. *(Scope Q3)*
- **FR9.2** A separate command runs the set against the live stack and live LM Studio. For each answerable question it reports whether it was answered and whether a citation matched the expected document and page. For each unanswerable one it reports whether it was declined. It also reports p95 end-to-end latency. It is not part of `mvnw verify`. *(Team Testing Posture)*

### FR10 Delivery artifacts (IB-08, IB-09)

- **FR10.1** Docker Compose runs the service and PostgreSQL with pgvector (≥ 0.8) on a named volume. LM Studio stays on the host. *(C-11, C-13)*
- **FR10.2** One release script runs verify, database backup, deploy and smoke check in order, stopping at the first failure. A smoke script (PowerShell, with a shell twin) uploads a sample PDF, waits for `ready`, asks a known question and checks the cited document and page. *(Team Deployment, Walking Skeleton)*
- **FR10.3** A README covers setup (LM Studio models, `.env`), the API, the evaluation command, and the architecture decisions as ADRs. It notes that changing the embedding model requires re-embedding every document. *(Initial description; RA-Q4)*

## Non-Functional Requirements

| ID | Category | Requirement | Pass/fail check | Origin |
|---|---|---|---|---|
| NFR1 | Performance | p95 end-to-end answer latency ≤ 15 s on the reference laptop (RTX 3080 laptop GPU) | Evaluation run (FR9.2) reports p95 ≤ 15 s | Feasibility Q1 |
| NFR2 | Confidentiality | No document text, chunk, question or embedding input is sent anywhere except the allow-listed LM Studio hosts and the database | Startup guard tests (FR7.2); review shows no other outbound HTTP client | C-01, project rule |
| NFR3 | Correctness | On the evaluation set, every answered question cites its expected document and page, and every unanswerable question is declined | Evaluation run: 0 wrong-citation answers, 5/5 declines | Intent Q3 |
| NFR4 | Correctness | On the evaluation set, at least 18 of the ~20 answerable questions are answered rather than declined | Evaluation run | [assumption], see Open Questions |
| NFR5 | Durability | Documents, chunks and statuses survive service and container restarts and redeploys | Restart test: a `ready` document is still listed and answerable afterwards | C-13 |
| NFR6 | Capacity | Handles up to about 50 PDFs of up to about 800 pages each (roughly 40,000 pages) | Load check at the bound: ingestion completes and NFR1 still holds | C-22 |
| NFR7 | Security | API key enforced per FR5. Compose publishes the service port on `127.0.0.1` by default | Integration tests for 401; Compose file review | C-03, R7 |
| NFR8 | Observability | Every log line for a request carries its request ID; no forbidden content is logged | Log-capture test asserts the presence of IDs and the absence of question and chunk text | FR6.2, FR6.3 |
| NFR9 | Testability | JaCoCo line coverage ≥ 80% enforced by `mvnw verify`. Tests are written before the code for citation and page-mapping logic (FR2.2, FR2.3, FR4.8, FR4.9) | Build fails below the floor | Team Testing Posture |
| NFR10 | Maintainability | Spotless with palantir-java-format passes in the build. Code is packaged by feature | Build | Team Code Style |
| NFR11 | Portability | Moving to a shared host needs configuration changes only, no code changes | All host settings in FR7.1; README describes the move | Feasibility Q7, C-16 |
| NFR12 | Reliability | A slow or down LM Studio never hangs requests: every LM Studio call has a configurable timeout | Tests with a stubbed slow server | Corner checklist: network |

## Constraints

- Java 17, Spring Boot, Spring AI. The LLM and embeddings are served by LM Studio's OpenAI-compatible API on the host, outside Docker. PostgreSQL with pgvector. *(Initial description; C-10 to C-13)*
- Open-source components only, with LM Studio and open-weight models as the exceptions. Zero budget, no deadline. *(C-30, C-31; project rule)*
- Text-based PDFs only. REST API only. *(C-14, C-15)*
- Maven Wrapper, JUnit 5, Mockito, AssertJ, Testcontainers, JaCoCo, Spotless (palantir). *(Team Testing Posture, Code Style)*

## Assumptions

- **A1:** The team's PDFs are text-based. *(Feasibility A3; scanned PDFs fail under FR2.7)*
- **A2:** A 4-bit 7–8B chat model plus an embedding model fit in the laptop GPU and meet NFR1. *(Feasibility A1, A2)*
- **A3:** One shared library with one shared key needs no per-object authorization. *(Intent Q1)*
- **A4:** Sequential ingestion (FR2.11 default 1) is acceptable, because uploads are infrequent and owner-driven.
- **A5:** The evaluation set uses public sample PDFs committed with the project. *(Scope document)*

## Out of Scope

Web UI. OCR and non-PDF formats. Conversation memory. Streaming responses. Per-user accounts or per-user document separation. Any cloud AI API, even as a fallback. Availability or failover targets. Printed page labels (citations use physical page numbers). *(Scope document Won't list; FR2.2)*

## Open Questions

- **OQ1 [assumption]:** the answered-rate target in NFR4 (≥ 18 of ~20) is my proposal. Confirm or change it at review.
- **OQ2:** there is no time target for ingesting an 800-page PDF. It is measured during Build and Test and only reported.
- **OQ3:** the relevance threshold and top *K* defaults are tuned from logged scores (FR6.3) during the walking skeleton.
