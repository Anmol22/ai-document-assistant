# Code Summary: u1-skeleton

Built from the approved `code-generation-plan.md` (Steps 1–21, all ticked), following `unit-test-instructions.md`.

## Result

The local build passes with `.\mvnw.cmd verify`: **BUILD SUCCESS**.

| Check | Result |
|---|---|
| Unit tests (Surefire) | 105 run, 0 failures, 0 errors, 0 skipped |
| Integration tests (Failsafe, real `pgvector/pgvector:0.8.7-pg17`) | 13 run, 0 failures |
| JaCoCo line coverage | **93.20%** (685/735), above the 80% floor. Branch coverage 77.0% (no branch gate) |
| Spotless (palantir-java-format) | clean, 68 files |
| ArchUnit | 7 tests green, including 3 negative fixtures proving the rules catch violations |

## Pinned versions

Java 21 (`release 21`); Spring Boot 4.1.2; Spring AI 2.0.2; `pgvector/pgvector:0.8.7-pg17`; Testcontainers 2.0.5 (Boot-managed); ArchUnit 1.5.1; Spotless 3.11.0 with palantir-java-format 2.103.0; JaCoCo 0.8.16; Maven Wrapper 3.3.4 running Maven 3.9.16.

## Files created or modified

- **Modified:** `.gitignore` (appended `.env`, `target/` and `*.log` after the AI-DLC block); plan checkboxes.
- **Build and root:** `pom.xml`, `mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties`, `Dockerfile`, `.dockerignore`, `docker-compose.yml`, `.env.example`, `scripts/verify-unit.ps1`, `scripts/smoke.ps1`, `scripts/smoke.sh`, `docs/adr/0001-pin-embedding-model.md`, `docs/adr/0002-current-spring-and-java-line.md`, `docs/adr/0003-runtime-image.md`, `samples/skeleton-sample.pdf`.
- **Main code** in `src/main/java/dev/docassistant/`, one package each for `answering`, `documents`, `gateway`, `index`, `ingestion`, `operations`, `security` and `startup`, plus `DocAssistantApplication`, `application.yml` and `db/migration/V1__baseline.sql`.
- **Tests** in `src/test/java/dev/docassistant/`:
  - one test class per component;
  - `ArchitectureTest`, `DocumentFlowIT`, `LogSafetyIT` and `KnowledgeIndexIT`;
  - fixtures (`SamplePdfGenerator`, `TestPdfs`);
  - ArchUnit negative fixtures;
  - support classes (`FakeModelGateway`, `PostgresIntegrationTest`, `ApiCalls`).
- The full list is in `source-manifest.json`.

## Test-first evidence (team Testing Contract)

- **Step 4 Red:** `.\mvnw.cmd -q test -Dtest=PageChunkerTest,PdfPageExtractorTest -Dsurefire.failIfNoSpecifiedTests=false` failed with compilation errors ("cannot find symbol" for `PageChunker`, `ChunkDraft`, `PageText` and `PdfPageExtractor`), before any implementation existed. **Step 5 Green:** 12 + 6 tests pass.
- **Step 6 Red:** `.\mvnw.cmd -q test -Dtest=CitationAssemblerTest -Dsurefire.failIfNoSpecifiedTests=false` failed to compile (`CitationAssembler` and `Citation` missing). **Step 7 Green:** 9 tests pass.
- The page 3/page 4 boundary case and the no-stall advance case are both in `PageChunkerTest`.

## Key implementation decisions

1. **The gateway uses the OpenAI Java SDK that Spring AI 2.0 wraps.** `LmStudioModelGateway` builds its own clients from guard-validated URLs, passing the base URL explicitly; the SDK would otherwise default to `api.openai.com`.
   - Chat and embeddings each get their own HTTP client: 5 s connect, 30 s read for chat, 60 s read for embeddings.
   - The SDK's own retries are off. The gateway retries only connection errors (200 ms, then 400 ms).
   - The `Authorization` header is stripped.
2. **`ModelGateway` and `KnowledgeIndex` are public interfaces** with package-private implementations, as in contract C3. The interface also has `embeddingModelName()`, so each chunk is stamped with its model (BR3.2, closing contract finding R-01).
3. **Spring Boot 4 needed three POM entries the plan did not name:** `spring-boot-starter-flyway` (Boot 4 moved Flyway auto-configuration into its own module), `spring-boot-starter-webmvc-test`, and the renamed `testcontainers-postgresql` and `testcontainers-junit-jupiter` artifacts.
4. **Spring AI's auto-configuration is off** (`spring.ai.model.*=none` plus explicit excludes), so no model client exists outside the gateway.
5. **`completeIngestion` uses `TransactionTemplate`** rather than `@Transactional`, because it is called from within its own class. It is still one transaction with `SELECT … FOR UPDATE`, a `processing` check, `storeAll`, then `ready`.
6. **Failure reasons are typed only.** An unreadable PDF gives `UNREADABLE_PDF`; no text or zero chunks gives `NO_EXTRACTABLE_TEXT`; a gateway failure gives `EMBEDDING_UNAVAILABLE`; any other unexpected failure, and an executor rejection, gives `INTERRUPTED`.
7. **`StartupChecks` also checks that the configured `EMBEDDING_DIMENSION` equals the column dimension,** alongside the planned probe-vs-column and stored-model checks.
8. **A real log leak was found and fixed.** Spring's handler exception resolver logs validation messages that contain the rejected value, which can be question text. That logger is raised to ERROR and `spring.mvc.log-resolved-exception=false` is set. `LogSafetyIT` now proves a sentinel question never reaches the logs.
9. **Smaller choices:**
   - New in-memory and config types: `IngestionResult` (sealed Success/Failure, as in C3), `PdfPageExtractor.Extraction`, the request and response DTOs, `IngestionProperties` and `AnsweringProperties`.
   - An upload with no file name is stored as `unnamed.pdf`.
   - The score is 1 minus the cosine distance.
   - No database elements were added beyond the plan.

## Tests written but not executed in this stage

- **The live end-to-end check, `scripts/verify-unit.ps1`.** It runs Compose up, the readiness wait and the smoke script, and needs LM Studio running with `qwen2.5-7b-instruct` and `nomic-embed-text-v1.5` loaded. It runs at the skeleton checkpoint.
- **The Docker image build and `docker compose up --build`.** Not run, so the Dockerfile and Compose file are written but untested until that check.

## Deviations from the plan

- The extra POM entries (decision 3) and the additional configured-dimension startup check (decision 7).
- `ProblemHandler` was written during Step 11 because the 404 test needed it. Its own tests are in Step 15.
- BR2.4: empty chunks are dropped, but no per-document count of dropped chunks is logged.
- The aim of full branch coverage for `PageChunker` (39 of 46 branches) and `CitationAssembler` (10 of 12) is not met. The line floor is met, and no branch gate is defined.

## Repair pass after review 1

- **R-01 (Critical): API key bypass via `/api;x=1/...` and `//api/...`.** `ApiKeyFilter` now fails closed and is registered on `/*`.
  - Every request needs the key unless its normalized path is on an explicit exempt list, and that list is empty in u1.
  - An exemption only applies when the raw URI is plain: no `;`, no `%`, no `\`, no `//`, no dot segments.
  - Regression tests: 14 path spellings in `ApiKeyFilterTest`, plus a new real-Tomcat `ApiKeyContainerIT`. A semicolon path without the key gets 401; with a valid key the same path gets the controller's 404.
- **R-02 (Minor): redirects.** A new `NoRedirectHttpClient` (OkHttp with `followRedirects(false)` and `followSslRedirects(false)`) is used for both the chat and embedding clients. Tests show a 302 or 307 to another host fails with a typed `ModelUnavailableException`, and the second server receives nothing.
- **R-03 (Minor): BR2.4.** `Ingestion` logs `ingestion.chunked documentId chunks droppedEmptyChunks`, covered by `PageChunkerTest` and `LogSafetyIT`.
- **Build after the repair:** `.\mvnw.cmd verify` passes. 123 unit tests and 16 integration tests, 0 failures. Line coverage is 92.15%.
- **New files:** `src/main/java/dev/docassistant/gateway/NoRedirectHttpClient.java` and `src/test/java/dev/docassistant/ApiKeyContainerIT.java`. The other changed files sit inside the `src/main/` and `src/test/` paths already listed in `source-manifest.json`.
- **Note for u4:** unknown paths without a key now return 401 rather than 404. u4 adds health and the docs pages to `SecurityConfiguration.EXEMPT_PATHS`.

## Environment notes

- Docker Desktop was started during the build so the integration tests could run for real.
- On this machine, `java` on the PATH is 17 while `JAVA_HOME` is Corretto 21; the Maven Wrapper uses `JAVA_HOME`.
- `mvnw` needs LF line endings; the Dockerfile normalises them.
- LM Studio must use "Serve on Local Network" and be allowed through the Windows firewall (`.env.example` explains this).
- Nothing has been committed yet.
