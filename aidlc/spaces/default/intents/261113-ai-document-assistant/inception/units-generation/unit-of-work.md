# Units of Work

Inputs: `inception/domain-design/components.md` and `decisions.md` (ADR-001 to ADR-006), `inception/requirements-analysis/requirements.md`, `inception/user-stories/stories.md`. Plan confirmed in `units-generation-questions.md` (Q1–Q3).

## Deployment Model

- **One deployable service:** a Spring Boot modular monolith with one package per domain component (`documents`, `ingestion`, `index`, `answering`, `gateway`, `security`, `operations`). It runs in Docker Compose next to PostgreSQL with pgvector. LM Studio stays on the host (Q1).
- **One separate on-demand module:** the evaluation runner, a client of the service's REST API. It is excluded from the default `mvnw verify` (ADR-005).
- Every service Unit adds code to the same deployable. A Unit is a vertical slice of work, not a separate deployment.
- Construction builds one Unit at a time (Q3). The dependency graph in `unit-of-work-dependency.md` records only real code dependencies, and Delivery Planning picks the order.

## Unit Index

| Unit ID | Directory | Kind | Complexity | Deployment | Components touched |
|---|---|---|---|---|---|
| U1 | u1-skeleton | service | L | shared (the service) | all service components, minimal versions |
| U2 | u2-grounded-answering | service | M | shared (the service) | QuestionAnswering, KnowledgeIndex, ModelGateway, DocumentLibrary |
| U3 | u3-ingestion-lifecycle | service | L | shared (the service) | DocumentLibrary, Ingestion, KnowledgeIndex, ModelGateway |
| U4 | u4-access-operations | service | M | shared (the service) | AccessControl, Operations |
| U5 | u5-evaluation | library | M | standalone on-demand module | EvaluationRunner |
| U6 | u6-release-docs | packaging | S | build and distribution artefacts | none (scripts, Compose, docs) |

## U1: u1-skeleton (walking skeleton)

**Description:** the smallest working integrated slice. One text-based PDF is uploaded, processed in the background, embedded through live LM Studio and stored in pgvector, and one question gets an answer citing the correct document and page. It proves the integration points first: Docker reaching LM Studio on the host, and the embedding dimension matching the vector column.

**Responsibilities:**
- Project scaffold: Maven Wrapper, Spring Boot, Spring AI, Spotless (palantir), JaCoCo 80% floor, Testcontainers base, and the ArchUnit rule that only ModelGateway may use Spring AI model clients (ADR-003)
- Schema migrations for `documents` and `chunks` (vector column, HNSW index)
- ModelGateway: chat and embedding clients, base-URL allow-list check at startup (FR7.2), separate timeouts
- KnowledgeIndex: store chunks, top-K search, startup dimension check (FR7.3)
- DocumentLibrary (minimal): upload, `pending` → `processing` → `ready`, status endpoint, and the atomic "store chunks + mark ready" transaction (ADR-002)
- Ingestion: per-page extraction and page-bound chunking, **test-first** (FR2.2, FR2.3)
- QuestionAnswering (minimal): retrieve, prompt, answer, and citations from retrieval metadata, **test-first** (FR4.8)
- Docker Compose (service plus pgvector) and the smoke script (`scripts/smoke.ps1` and `scripts/smoke.sh`)
- A placeholder API key requirement so the skeleton is never open. The full exemptions come in U4

**Boundaries:** none of the edge-case handling beyond what the happy path needs. Validation, duplicates, failure reasons and retries are U3; threshold, not-found and citation validation are U2.

**Notes:** verified with the team's Construction Verification Command (Compose up plus the smoke script against live LM Studio). Later Units start only after the owner approves the skeleton.

## U2: u2-grounded-answering

**Description:** turns basic answering into correctness-first answering.

**Responsibilities:** the relevance threshold and not-found response (FR4.5, FR4.10); citation validation, dropping unknown labels and turning no-valid-citation into not-found, **test-first** (FR4.9); scoped questions with pgvector iterative scans (FR4.2–FR4.4); the empty library response (FR4.12); question validation (FR4.1); delimited prompt and injection resistance (FR4.7); LM Studio unavailable and timeout mapped to 503 (FR6.4, NFR12).

**Boundaries:** owns no persistence changes except search queries. Error codes are defined here and rendered by U4's central handler. Until U4 lands, U2's own tests assert the exceptions.

## U3: u3-ingestion-lifecycle

**Description:** the full document lifecycle: robust uploads and processing, plus library management.

**Responsibilities:** upload validation by type, signature, empty file and size, with multipart limits raised (FR1.2–FR1.4); duplicate rejection by content hash (FR1.5); failure reasons `NO_EXTRACTABLE_TEXT`, `UNREADABLE_PDF` and `EMBEDDING_UNAVAILABLE` (FR2.7–FR2.9); retries on connection errors only (ADR-003); bounded ingestion concurrency (FR2.11); restart recovery to `INTERRUPTED` (FR2.10); list documents (FR3.1); delete with chunks in one transaction (FR3.3); cancel during processing (FR3.4).

**Boundaries:** library management lives here because delete and cancel depend directly on the ingestion lifecycle (Q2).

## U4: u4-access-operations

**Description:** security and operability of the service.

**Responsibilities:** the AccessControl filter with constant-time key comparison and the exemptions for health and the docs pages (FR5.1–FR5.3, ADR-006); springdoc OpenAPI and Swagger UI with API key entry (FR8); the health endpoint for the database and LM Studio (FR6.1); request ID propagation (FR6.2); log-safety rules and tests (FR6.3); the central JSON error handler and error-code catalogue (FR6.4); the Compose port bound to 127.0.0.1 (NFR7).

## U5: u5-evaluation

**Description:** the on-demand evaluation module (ADR-005).

**Responsibilities:** public sample PDFs committed under the module; an evaluation set of about 20 answerable questions (expected document and page) and about 5 unanswerable ones (FR9.1); a runner that reads the service URL and API key from the environment, uploads and waits for ready, asks every question, scores citations and declines, and reports p95 latency and pass or fail against NFR1, NFR3 and NFR4 (FR9.2).

**Boundaries:** excluded from the default `mvnw verify`, and never part of the service image.

## U6: u6-release-docs

**Description:** release and documentation artefacts.

**Responsibilities:** the single release script (verify → `pg_dump` backup → `docker compose up -d --build` → smoke check, stopping at the first failure) (FR10.2); versioned image tags; a committed `.env.example` covering every setting (FR7.1); the README with setup, API, evaluation command, moving to a shared host, the re-embedding note and the ADRs (FR10.3, NFR11).

**Boundaries:** contains no application logic.
