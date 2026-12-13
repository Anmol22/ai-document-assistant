# Code Generation Plan: u1-skeleton (walking skeleton)

## Summary

- Builds: the end-to-end slice (upload a PDF → page-bound chunks embedded via LM Studio → pgvector → ask → cited answer), plus the startup safety checks, Compose, and the smoke and verify scripts
- Touches: `git init`, `.gitignore` (adds `.env` and `target/`), `pom.xml`, Maven Wrapper, `src/main/java/dev/docassistant/**`, `src/main/resources/{application.yml,db/migration/V1__baseline.sql}`, `src/test/**`, `Dockerfile`, `docker-compose.yml`, `.env.example`, `scripts/{verify-unit.ps1,smoke.ps1,smoke.sh}`, `docs/adr/`
- Tests: about 60 tests. Unit tests across 12 components (5–8 each). Testcontainers integration tests for KnowledgeIndex and the upload → ready → ask flow. ArchUnit and log-safety tests. Page-mapping and citation tests are written first

Inputs: `construction/u1-skeleton/functional-design/` (functional-spec.md, rules.md BR1.1–BR5.6, entities.md), `construction/u1-skeleton/nfr-requirements/` and `nfr-design/`, `construction/u1-skeleton/infrastructure-design/`, `inception/contract-design/contract-summary.md` (C1–C5), `inception/units-generation/unit-of-work.md`, and `inception/requirements-analysis/requirements.md`. Stories: US1.1, US2.1, US2.2, US4.2, US4.3, US5.6.

**Stack (ADR-007, ADR-009):** Java 21 (`release 21`), Spring Boot 4.1.x, Spring AI 2.0.x (OpenAI-compatible chat and embedding, PDF page reader), PostgreSQL with pgvector, Flyway, JDBC (`JdbcClient`), JUnit 5, Mockito, AssertJ, Testcontainers, ArchUnit, JaCoCo, and Spotless with palantir-java-format. Exact patch versions are checked against Maven Central and Docker Hub in Step 2 and pinned. Root package: `dev.docassistant`.

**Testing order (team Testing Contract, custom):** tests are written before the implementation for page mapping (Steps 4–5) and citations (Steps 6–7). Every other layer is implemented first, then its tests are written and run.

## Steps

- [x] **Step 1: Repository initialisation** (team Way of Working)
  - Run `git init -b main`.
  - Append `.env`, `target/` and `*.log` to the end of the existing `.gitignore`, outside the AI-DLC block. This is the one change to a file you already had, and it is needed so secrets are never committed (NFR7.2).

- [x] **Step 2: Maven project scaffold and production configuration** (all stories)
  - `pom.xml`:
    - Parent: Spring Boot 4.1.x. `maven.compiler.release=21`.
    - Spring AI 2.0.x BOM.
    - Dependencies: `spring-boot-starter-web`, `spring-boot-starter-jdbc`, `spring-boot-starter-validation`, `spring-ai-starter-model-openai`, `spring-ai-pdf-document-reader`, `flyway-core`, `flyway-database-postgresql`, `postgresql`.
    - Test dependencies: `spring-boot-starter-test`, `testcontainers` (postgresql and junit-jupiter), `archunit-junit5`.
    - Plugins: Spotless (palantir-java-format, `check` bound to `verify`); JaCoCo with a `check` rule of LINE COVEREDRATIO ≥ 0.80, excluding only `DocAssistantApplication` (NFR9.1); Surefire (`*Test`); Failsafe (`*IT`).
  - Maven Wrapper (`mvnw`, `mvnw.cmd`, `.mvn/wrapper/`).
  - `DocAssistantApplication`.
  - `application.yml`:
    - Every setting comes from an environment variable with no default for URLs, the key or models (NFR2.1, NFR11.1).
    - Spring AI's OpenAI auto-configuration is disabled, so no client is built outside the gateway.
    - The multipart limit is left at the framework default, which u3 raises.

- [x] **Step 3: Test runner bootstrap.** Confirm `.\mvnw.cmd -q test` runs (zero tests), then record the exact unit-scoped commands in `unit-test-instructions.md`.

- [x] **Step 4: Page mapping, tests first (Red)** (US2.2; BR2.1–BR2.4; AC2.2.2)
  - Write `PageChunkerTest`:
    - A short page is one chunk.
    - A long page cuts at a paragraph, else a sentence, else a hard cut.
    - The overlap is about 150 characters from the same page.
    - **The page 3/page 4 boundary yields one page-3 chunk and one page-4 chunk, never one chunk with both.**
    - Every chunk advances (no stall when a boundary falls within the overlap window; the next start is always after the previous start).
    - No empty or whitespace-only chunks.
    - Each chunk is at most `chunkSize + 200` characters.
    - Chunk indexes are sequential per page.
  - Write `PdfPageExtractorTest`: a 3-page fixture gives pages 1, 2, 3 in physical order; a page without text yields no `PageText`.
  - Run `.\mvnw.cmd -q test -Dtest=PageChunkerTest,PdfPageExtractorTest` and record the failing output.

- [x] **Step 5: Page mapping implementation (Green)**
  - `ingestion.PageText` (record), `ingestion.ChunkDraft` (record: pageNumber, chunkIndex, text), `ingestion.PageChunker` and `ingestion.PdfPageExtractor` (Spring AI page reader on in-memory bytes, NFR7.3).
  - Re-run the Step 4 command until it is green.

- [x] **Step 6: Citations, tests first (Red)** (US1.1; BR4.3–BR4.5; AC1.1.1–AC1.1.3)
  - Write `CitationAssemblerTest`:
    - `[S1]` and `[S3]` give two citations with their own pages.
    - A repeated `[S2]` gives one citation.
    - `[S9]` with 5 chunks is ignored.
    - Malformed labels such as `[S]`, `[S0]` and `[s2]` are ignored.
    - Excerpts are at most 200 characters and come from the chunk's own text.
    - Citations come in first-reference order.
    - The `Citation` record has no score component.
  - Run `.\mvnw.cmd -q test -Dtest=CitationAssemblerTest` and record the failing output.

- [x] **Step 7: Citations implementation (Green)**
  - `answering.Citation`, `answering.Answer` (records) and `answering.CitationAssembler`.
  - Re-run until green.

- [x] **Step 8: Model gateway, then its tests** (US4.2, US5.6; BR5.1, BR5.2; NFR2.1, NFR2.2, NFR12.1, NFR12.2, NFR12.4)
  - `gateway.ModelGatewayProperties`: chat and embedding base URLs and model names, the allowed hosts, timeouts (connect 5 s, chat 30 s, embedding 60 s), max retries 2 and backoff 200/400 ms.
  - `gateway.ModelEndpointGuard`: blank, unparseable or non-allow-listed URL → startup failure naming the setting or host.
  - `gateway.ModelGateway`:
    - Builds the Spring AI OpenAI chat and embedding clients from validated URLs only, with separate request factories.
    - `embed(List<String>)` (batches of 32), `chat(system, user)`, `probeEmbeddingDimension()`, `isReachable()`.
    - Retries connection errors only, never read timeouts.
  - `gateway.ModelUnavailableException`.
  - Tests: `ModelEndpointGuardTest`, and `ModelGatewayTest` against a JDK `HttpServer` stub (slow response → timeout without retry; connection refused → 2 retries then the exception; batching).

- [x] **Step 9: Database migration** (US2.2; entities.md; NFR5.3, NFR6.2) — `db/migration/V1__baseline.sql`:
  - `CREATE EXTENSION IF NOT EXISTS vector`.
  - Table `documents`, owned by DocumentLibrary (entities.md Document):
    - `id uuid PK`, `file_name text NOT NULL`, `content_hash char(64) NOT NULL`, `size_bytes bigint NOT NULL`.
    - `status text NOT NULL CHECK (status IN ('pending','processing','ready','failed'))`.
    - `failure_reason text NULL CHECK (failure_reason IN ('NO_EXTRACTABLE_TEXT','UNREADABLE_PDF','EMBEDDING_UNAVAILABLE','INTERRUPTED'))`.
    - `page_count int NULL`, `uploaded_at timestamptz NOT NULL`, `updated_at timestamptz NOT NULL`.
    - `CHECK ((status = 'failed') = (failure_reason IS NOT NULL))`.
  - Table `chunks`, owned by KnowledgeIndex (entities.md Chunk):
    - `id uuid PK`, `document_id uuid NOT NULL REFERENCES documents(id) ON DELETE CASCADE`, `file_name text NOT NULL`, `page_number int NOT NULL CHECK (page_number >= 1)`, `chunk_index int NOT NULL`, `text text NOT NULL`, `embedding vector(768) NOT NULL`, `embedding_model text NOT NULL`.
    - `UNIQUE (document_id, page_number, chunk_index)`.
  - Index: `chunks_embedding_hnsw USING hnsw (embedding vector_cosine_ops)`.

- [x] **Step 10: KnowledgeIndex, then its tests** (US2.2, US4.3; BR3.1, BR3.2, BR4.1; NFR5.2, NFR6.2)
  - `index.KnowledgeIndex` (public interface) with a package-private JDBC implementation:
    - `storeAll` and `removeAll` both join the caller's transaction.
    - `search(query, topK, Optional<Set<UUID>>)` orders by `<=>`.
    - `isEmpty()`, `columnDimension()` (reads the dimension of `chunks.embedding` from the catalog) and `storedEmbeddingModels()`.
  - Records: `index.ChunkToStore` (fileName, page, chunkIndex, text, embedding, **embeddingModel**) and `index.RetrievedChunk`.
  - Test: `KnowledgeIndexIT` (Testcontainers `pgvector/pgvector`) covering store and search order, scoped search, removeAll cascade, the column dimension of 768, stored models, and rollback leaving no rows.

- [x] **Step 11: DocumentLibrary and ingestion orchestration, then their tests** (US2.1, US2.2; BR1.1–BR1.5, BR3.1)
  - `documents.Document` (record), `documents.DocumentRepository` (JDBC).
  - `documents.DocumentLibrary`:
    - `accept(bytes, fileName)` → pending, then submits to `ingestionExecutor` (concurrency from configuration, default 1).
    - `get(id)`.
    - `completeIngestion`: one `@Transactional` with `SELECT … FOR UPDATE`; status must be `processing`; then `storeAll`, and `ready` with the page count.
    - `markFailed(id, reason)` uses typed reasons only: extraction failure → `UNREADABLE_PDF`, no text or zero chunks → `NO_EXTRACTABLE_TEXT`, gateway failure → `EMBEDDING_UNAVAILABLE`. There is no generic reason.
  - `ingestion.Ingestion`: extract, chunk, embed in batches. It writes nothing.
  - `documents.DocumentController`: `POST /api/v1/documents` (multipart) → 202 with `Location`; `GET /api/v1/documents/{id}`.
  - Tests:
    - `DocumentLibraryTest` (Mockito): transitions, refusal when not processing, typed failure mapping, zero chunks → failed.
    - `DocumentControllerTest` (MockMvc): 202 with body and Location; 404 for an unknown ID; a file name with `../` stored verbatim.

- [x] **Step 12: Question answering, then its tests** (US1.1; BR4.1, BR4.2; NFR1.1–NFR1.3)
  - `answering.PromptBuilder`: the system message is separate; each chunk is wrapped as `<source id="Sk">`.
  - `answering.QuestionAnswering`:
    - Embeds once and searches topK (default 5).
    - With no chunks retrieved, it returns `answered=false` with the fixed message "The documents do not contain an answer to this question." and no model call. u2 refines this.
    - Otherwise it chats once and assembles citations.
    - It logs duration, chunk IDs and scores.
  - `answering.QuestionController`: `POST /api/v1/questions` `{question}` → `AnswerResponse`.
  - Tests: `PromptBuilderTest`; `QuestionAnsweringTest` (fake gateway: exactly 1 embed and 1 chat; topK bound; zero chunks → no chat call); `QuestionControllerTest`.

- [x] **Step 13: API key check, then its tests** (BR5.3; NFR7.1)
  - `security.ApiKeyProperties`; startup fails when the key is blank.
  - `security.ApiKeyFilter` on `/api/**` with a constant-time compare (`MessageDigest.isEqual`) → 401.
  - Test: `ApiKeyFilterTest` (missing, wrong and correct key; blank configuration fails startup).

- [x] **Step 14: Startup checks, then their tests** (US4.3; BR5.4, BR5.5; NFR12.5)
  - `startup.StartupChecks` (an `ApplicationRunner` after Flyway; it owns the wiring between gateway and index):
    - It compares the probe dimension with `KnowledgeIndex.columnDimension()`.
    - It compares the configured embedding model with `storedEmbeddingModels()`.
    - A mismatch fails startup, naming both values and pointing to the re-embedding note.
  - Test: `StartupChecksTest`.

- [x] **Step 15: Minimal Problem Details rendering, then its tests** (contract C2; NFR design Q1)
  - `operations.ErrorCode` (`LLM_UNAVAILABLE`, `DOCUMENT_NOT_FOUND`).
  - `operations.CatalogueException`; `ModelUnavailableException` and `DocumentNotFoundException` extend it, so gateway depending on operations is accepted.
  - `operations.ProblemHandler` (`@RestControllerAdvice`) → `ProblemDetail` with `code` and no stack trace. `detail` never contains question or document text.
  - Test: `ProblemHandlerTest` (503 `LLM_UNAVAILABLE`; 404 `DOCUMENT_NOT_FOUND`; no stack trace).

- [x] **Step 16: Architecture and log-safety tests** (US5.6; BR5.6; NFR2.3, NFR8.1)
  - `ArchitectureTest` (ArchUnit):
    - Only `..gateway..` may depend on `org.springframework.ai.chat..`, `org.springframework.ai.embedding..`, `org.springframework.ai.openai..`.
    - Only `..gateway..` may use `RestClient`, `RestTemplate`, `WebClient`, `java.net.http.HttpClient` or `java.net.URL#openConnection`.
    - Package-private implementations are not used across packages.
  - `LogSafetyIT`: runs upload, ingestion (both successful and failing) and a question with sentinel strings, then asserts none appear in the captured logs.
  - `DocumentFlowIT` (Testcontainers + fake gateway): upload → ready → ask → cited page.

- [x] **Step 17: Sample PDF fixture** (US1.1, US2.2; team Test data)
  - `src/test/java/.../fixtures/SamplePdfGenerator` (PDFBox) writes `samples/skeleton-sample.pdf`:
    - 3 pages of project-authored public text.
    - Page 2 states "The Aurora project launch date is 14 March 2027."
  - The generated file is committed and used by the tests and the smoke script.

- [x] **Step 18: Container and environment artifacts** (infrastructure-specification, ADR-009, ADR-010)
  - `Dockerfile`: build on `eclipse-temurin:21-jdk` (`mvnw package -DskipTests`), run on `eclipse-temurin:21-jre`, user 10001.
  - `.dockerignore`.
  - `docker-compose.yml`:
    - `db` on `pgvector/pgvector:pg17`, pinned tag, with a `pg_isready` healthcheck and the `pgdata` volume.
    - `app` with `depends_on: service_healthy`, `127.0.0.1:8080:8080`, `extra_hosts: host.docker.internal:host-gateway`, `env_file: .env`, and log rotation of 10m × 3.
  - `.env.example` documents every key with placeholders, including the pinned `EMBEDDING_MODEL=nomic-embed-text-v1.5` and `EMBEDDING_DIMENSION=768` (delivery-planning Q3), and a note that LM Studio's server must listen on the network interface (not loopback only) and be allowed through the Windows firewall for `host.docker.internal` to reach it.

- [x] **Step 19: Verify and smoke scripts** (team Walking Skeleton; Construction Verification Command)
  - `scripts/verify-unit.ps1` runs these stages and stops at the first failure with a non-zero exit:
    1. `mvnw.cmd verify`.
    2. `docker compose up -d --build`.
    3. A readiness wait that polls `http://127.0.0.1:8080/api/v1/documents/00000000-0000-0000-0000-000000000000` with the key until a 404 arrives, for up to 120 s. On a timeout, or when the `app` container has exited, it prints `docker compose logs app` and exits 1.
    4. `scripts/smoke.ps1`.
  - `scripts/smoke.ps1` and its twin `scripts/smoke.sh`:
    - Upload the sample PDF, then poll until `ready` (300 s).
    - Ask "When is the Aurora project launch date?".
    - Assert that a citation has file `skeleton-sample.pdf` and page 2.
    - Print the duration. The API key is read from the environment and never echoed.

- [x] **Step 20: Decision records** (delivery-planning Q3; ADR-007 to ADR-010)
  - `docs/adr/0001-pin-embedding-model.md`: the pinned model and dimension, why, and that a change requires re-embedding (with the startup check).
  - `docs/adr/0002-current-spring-and-java-line.md`: carries ADR-007 and ADR-009.
  - `docs/adr/0003-runtime-image.md`: carries ADR-010, including the distroless follow-up.
  - The README itself is u6's deliverable.

- [x] **Step 21: Full local build.** Run `.\mvnw.cmd verify` (Spotless, unit, integration, ArchUnit, and the JaCoCo floor) and record the result. The live check (`scripts/verify-unit.ps1`) needs LM Studio and is run at the skeleton checkpoint.

## Assumptions

- Step 9 adds `documents.content_hash` and `documents.size_bytes` now, although duplicate rejection and the size limit arrive in u3. Both are in entities.md, and adding them in the baseline avoids an early migration.
- Step 12 returns `answered=false` with a fixed message when retrieval finds nothing, so the skeleton never calls the model with no context. u2 replaces this with the full threshold and not-found rules.

## Testing Contract

```json
{
  "version": 1,
  "methodology": "custom",
  "source": "team",
  "ordering": "Tests are written before implementation for the citation and page-mapping logic; for every other layer, implement the layer, then write and run its tests.",
  "scope": "mvp",
  "test_strategy": "standard",
  "project_type": "greenfield",
  "applicable_notes": [
    {
      "layer": "org",
      "text": "We treat tests as a first-class deliverable in every Bolt. The specific\nmethodology (TDD, BDD, ATDD, or classic test-after) is affirmed at\npractices-discovery and recorded in `team.md` under this heading with explicit\n`Methodology` and `Ordering` fields; Code Generation resolves those fields\nindependently from coverage, tooling, and scope notes.\n\nWhen no posture has been affirmed, our default per scope is:\n- **Methodology**: test-after\n- **Ordering**: implement each applicable testable layer, then write and run\n  that layer's tests.\n- `mvp`, `enterprise`, `feature`, `infra` add an 80% line-coverage\n  floor and CI execution before merge.\n- `bugfix`, `security-patch` add a targeted regression for the specific\n  bug/vulnerability and require the existing suite to remain green.\n- `express` uses the Minimal strategy: requirement-driven unit tests (one per\n  requirement, with a happy-path floor per component); existing tests remain\n  green.\n- `poc`, `refactor`, `workshop`, `classic` add no extra new-test floor and require the\n  existing suite to remain green.\n\nThe active `Test Strategy` still applies in every scope and determines test\nvolume/types. Scope floors are additive; they never reduce or replace the\nselected strategy.\n\nBuild and Test verifies defined coverage floors and affirmed quality targets;\nthey may not be weakened to make a step pass.\n\nAffirm a stricter posture in `team.md` if the team commits to one."
    },
    {
      "layer": "team",
      "text": "Tests are part of every Bolt, not a separate step at the end.\n\n- **Methodology**: custom\n- **Ordering**: Tests are written before implementation for the citation and page-mapping logic; for every other layer, implement the layer, then write and run its tests.\n- **Methodology evidence**: the owner chose test-first for citation and page mapping because tests written straight after the agent's own code tend to approve whatever the code does, bugs included. Citation correctness is the product's core promise, so its expected behaviour is pinned down before the code exists. Elsewhere, test-after keeps the pace up.\n- **Build tool**: Maven with the Maven Wrapper committed (`mvnw` / `mvnw.cmd`), so the build runs without a separate Maven install.\n- **Unit tests**: JUnit 5, Mockito and AssertJ. LM Studio is replaced by fakes in unit tests (test doubles of the chat and embedding models, or a stubbed HTTP server), so unit tests never need LM Studio running.\n- **Integration tests**: Testcontainers with the `pgvector/pgvector` PostgreSQL image for the repository and vector-search layer. They need Docker Desktop running and nothing else.\n- **Coverage floor**: JaCoCo enforces an 80% line-coverage floor in the build, so falling below it fails `mvnw verify`. Any exclusion (for example the Spring Boot main class) is listed in the POM.\n- **Verify command**: `mvnw.cmd verify` on Windows (`./mvnw verify` elsewhere) runs the formatting check, compile, unit tests, integration tests and the coverage check. With no CI server, this local build stands in for \"CI execution before merge\".\n- **Evaluation set** (backlog IB-07): the roughly 20 answerable and 5 unanswerable questions run against the live stack and live LM Studio. It is a separate command, not part of the verify command and not a coverage gate, because its result depends on the loaded model. We run it before tagging a release and after any model or prompt change.\n- **Test data**: only public sample PDFs are committed. Confidential documents never enter the repository or the test suite.\n- Every test covers the happy path and at least two error or edge cases. Tests that pass regardless of the implementation are not accepted."
    }
  ],
  "obligations": {
    "strategy": "standard",
    "strategy_volume": [
      "Five to eight tests per component.",
      "Unit tests plus integration tests for key boundaries.",
      "Add E2E, performance, or security tests when requirements demand them."
    ],
    "scope_floor": [
      "Meet an 80% line-coverage floor.",
      "Run the selected tests in CI before merge."
    ],
    "combination_rule": "Apply every selected-strategy obligation and every scope-floor obligation; neither replaces the other, and a targeted scope regression may add the narrowest necessary test type beyond the strategy default."
  },
  "plan_profile": {
    "methodology": "custom",
    "runner_step": "Bootstrap the minimal test runner/configuration and record the exact unit-scoped command.",
    "runner_ready_before_first_test": true,
    "testable_layers": [
      "Data model / database behavior",
      "Repository / data access",
      "Business logic",
      "API / endpoint",
      "Frontend behavior"
    ],
    "steps": [
      "Project structure and production configuration skeleton.",
      "Bootstrap the minimal test runner/configuration and record the exact unit-scoped command.",
      "Custom ordering - Tests are written before implementation for the citation and page-mapping logic; for every other layer, implement the layer, then write and run its tests.",
      "Implementation and tests - preserve that exact ordering; do not convert it to layer-local TDD.",
      "Environment/build configuration.",
      "Documentation and traceability."
    ]
  },
  "input_sha256": "sha256:3e7206aea59768ea9f64ff1fe67a339e81f4ba696c601a4a0816ea80b90d1c22",
  "contract_sha256": "sha256:101ce2fce3dca8f9e0ff968aaf00457a8024706f7913bba996c8296ac14eaf01"
}
```
