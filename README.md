# AI Document Assistant

Upload text-based PDFs and ask questions about them. Every answer is grounded in your documents and cites the
file and page it came from. Everything runs on your own machine: the models run in LM Studio, the documents and
their embeddings live in PostgreSQL with pgvector, and nothing is sent to a cloud AI service.

## What it is

- **Upload** a PDF through the REST API. It is checked, its text is extracted page by page, split into chunks,
  embedded and stored. You can follow its status: `pending`, `processing`, `ready` or `failed`.
- **Ask** a question across the whole library or only the documents you name. The service finds the most
  relevant chunks, asks the chat model to answer only from them, and returns the answer with citations
  (document, file name, page and a short excerpt).
- **Declines instead of guessing.** When no chunk is relevant enough, or the model finds no answer in the
  sources, the reply says the documents don't cover it.
- **Manage the library.** List documents, look one up, delete one. The same PDF is not stored twice.
- **Evaluate** answer quality and speed with a separate command that runs a fixed question set.

### Stack

| Part | Choice |
|---|---|
| Language and framework | Java 21, Spring Boot 4.1, Spring AI 2.0 |
| Models | LM Studio on the host, OpenAI-compatible API: `qwen2.5-7b-instruct` for chat, `nomic-embed-text-v1.5` (768 dimensions) for embeddings |
| Storage | PostgreSQL 17 with pgvector (HNSW index, cosine distance), schema managed by Flyway |
| PDF text | Spring AI PDF reader (Apache PDFBox) |
| API docs | springdoc OpenAPI and Swagger UI |
| Build and tests | Maven Wrapper, JUnit 5, Testcontainers, ArchUnit, JaCoCo (80% line coverage floor), Spotless |
| Run | Docker Compose: an `app` container and a `db` container; LM Studio stays outside Docker |

### How a question is answered

1. The question is embedded with the same model used for the documents.
2. pgvector returns the top chunks (5 by default), optionally only from the documents you named.
3. Chunks below the relevance threshold (cosine similarity 0.55 by default) are dropped. If none is left, the
   service answers "not in the documents" without calling the chat model.
4. The remaining chunks go to the chat model as numbered sources, marked as reference material and never as
   instructions, and the model must cite a source for every statement.
5. The service maps each cited source back to its document and page and returns the answer with its citations.

### Built-in safeguards

- An API key (`X-API-Key` header) on every `/api` endpoint. Only the health endpoint and the API docs are open.
- Model URLs must point at an allow-listed local host; startup fails otherwise. There is no default model address.
- Startup refuses an embedding model or dimension that doesn't match the stored data.
- One chat call at a time; a question that waits too long gets `429 LLM_BUSY` with `Retry-After`.
- Timeouts and bounded retries on every model call.
- Limits on upload size, page count, extracted text and extraction time for hostile PDFs.
- Errors use RFC 9457 Problem Details with a fixed `code` and a `requestId`. Logs never contain question text,
  document text or the API key.
- The app runs as a non-root user, the database publishes no port, and the app listens on `127.0.0.1` only.

## Requirements

- Docker Desktop (or Docker Engine with Compose v2)
- LM Studio with the server on port 1234 and two models downloaded:
  - a chat model, Qwen2.5-7B Instruct by default
  - the embedding model Nomic Embed Text v1.5
- JDK 21, only to run the tests, the release script or the evaluation (the app itself builds inside Docker)
- On Windows, PowerShell and `curl.exe` (both come with Windows 10 and 11) for the scripts

## Setup

1. **LM Studio.** Load both models and start the server on port 1234. In the Developer tab, switch on
   **Serve on Local Network**, so the app container can reach it at `host.docker.internal`. On Windows, allow
   LM Studio through the firewall on private networks. Open `http://localhost:1234/v1/models` and note the
   two model ids exactly as listed.
2. **Configuration.** Copy `.env.example` to `.env` and fill it in. `.env` is git-ignored: never commit it.
   - `API_KEY`: a long random value (letters and digits).
   - `DB_USER`, `DB_PASSWORD`: credentials for the database container.
   - `CHAT_MODEL`, `EMBEDDING_MODEL`: the ids from step 1. LM Studio may list the embedding model as
     `text-embedding-nomic-embed-text-v1.5`.
   - Every other setting has a default and a comment in `.env.example`.
3. **First start.** LM Studio must be serving before the app starts, because the app checks the embedding model
   at startup.
   ```
   docker compose up -d --build
   docker compose logs -f app
   ```
   Wait for `Started DocAssistantApplication`.
4. **Check it.** `http://127.0.0.1:8080/actuator/health` returns `UP` when the database and LM Studio are both
   reachable (`DEGRADED` when only LM Studio is not). Then run the smoke check, which uploads a sample PDF,
   asks a known question, checks the citation and deletes the sample:
   ```
   powershell -NoProfile -ExecutionPolicy Bypass -File scripts\smoke.ps1
   ```
   On macOS or Linux: `./scripts/smoke.sh`.

`docker compose down` stops the stack and keeps your documents. `docker compose down -v` also deletes them.

## Using the API

Open Swagger UI at `http://127.0.0.1:8080/swagger-ui.html`, click **Authorize** and enter your API key.
The OpenAPI description is at `/v3/api-docs`.

| Method and path | What it does |
|---|---|
| `POST /api/v1/documents` | Upload a PDF (multipart field `file`). Returns `202` with the document and its status |
| `GET /api/v1/documents` | List every document, newest first |
| `GET /api/v1/documents/{id}` | One document: status, page and chunk counts, failure reason if any |
| `DELETE /api/v1/documents/{id}` | Delete a document and its chunks. Returns `204` |
| `POST /api/v1/questions` | Ask a question. Body: `question` (up to 2,000 characters) and optional `documentIds` |
| `GET /actuator/health` | Health of the service, the database and LM Studio. No key needed |

Example with curl (replace the placeholders):

```
curl -H "X-API-Key: <your-api-key>" -F "file=@handbook.pdf;type=application/pdf" http://127.0.0.1:8080/api/v1/documents

curl -H "X-API-Key: <your-api-key>" http://127.0.0.1:8080/api/v1/documents/<document-id>

curl -H "X-API-Key: <your-api-key>" -H "Content-Type: application/json" -d "{\"question\": \"What are the opening hours?\"}" http://127.0.0.1:8080/api/v1/questions
```

An answer looks like this:

```json
{
  "answered": true,
  "answer": "The library opens at 9 AM on weekdays [S1].",
  "citations": [
    { "documentId": "<uuid>", "fileName": "handbook.pdf", "page": 3, "excerpt": "..." }
  ]
}
```

Common error codes: `MISSING_FILE`, `FILE_TOO_LARGE`, `UNSUPPORTED_MEDIA_TYPE`, `DUPLICATE_DOCUMENT` (`409`, with
the existing document's id), `DOCUMENT_NOT_FOUND`, `INVALID_QUESTION`, `UNKNOWN_DOCUMENT_IDS`, `LLM_BUSY` (`429`),
`LLM_UNAVAILABLE`. A document that can't be read ends `failed` with `NO_EXTRACTABLE_TEXT`, `UNREADABLE_PDF`,
`EMBEDDING_UNAVAILABLE` or `INTERRUPTED`.

v1 reads text-based PDFs only. Scanned PDFs need OCR, which is out of scope.

## Tests

```
mvnw.cmd verify                              # Windows
./mvnw verify                                # macOS or Linux
```

`verify` runs the Spotless format check, unit tests (`*Test`), integration tests (`*IT`, with Testcontainers,
so Docker must be running), ArchUnit rules and the JaCoCo 80% line coverage floor. Unit tests use fakes for
LM Studio and never need it running.

`scripts\verify-unit.ps1` runs the whole chain: both builds, `docker compose up -d --build`, a readiness wait
and the smoke check.

## Evaluation

The evaluation command loads four public sample PDFs (in `evaluation/`), asks 25 fixed questions (20 with an answer
in the documents and 5 without), checks every citation and every decline, and measures the
95th percentile answer time. It prints PASS or FAIL against the answer-quality and speed targets.

```
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\evaluate.ps1
```

On macOS or Linux: `./scripts/evaluate.sh`. Exit codes: `0` PASS, `1` FAIL (a finding about answers or speed),
`2` could not run (a setup problem).

It needs the stack up, LM Studio running and a quiet machine, because the questions compete for the chat model.
It is a separate Maven project (`evaluation/pom.xml`) and never runs in `mvnw verify`. Run it before a release
and after changing a model, the prompt or the relevance threshold.

## Release

```
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\release.ps1 -Version <x.y.z>
```

The script stops at the first failure. Exit codes: `0` passed, `1` a step failed, `2` could not start
(nothing changed).

| Step | What it does |
|---|---|
| 1 preconditions | Checks the version form, the `.env` names, that Docker answers, that LM Studio is up when the app is running, and that no image of this version exists yet |
| 2 verify | `mvnw verify`, then the evaluation module's `verify` |
| 3 build | Builds `doc-assistant:<version>` while the old app keeps serving |
| 4 backup | Stops the app, dumps the database inside the `db` container, checks the dump and copies it to `backups/` |
| 5 deploy | Starts the new version (the database is left alone) |
| 6 ready | Waits up to 120 s for health `UP` |
| 7 smoke | Runs the smoke check |

- The app is down only from the start of the backup until the new version is ready: usually under a minute.
- A version whose image already exists is refused. `-AllowRebuild` replaces it, and the script says so.
- The script never tags or pushes. After a passed release it prints the tag command for you to run, for
  example `git tag v<x.y.z>`.
- Backups go to `backups/` (git-ignored and Docker-ignored) as `docassistant-<UTC time>-v<version>.dump`, and
  each attempt adds a line to `backups/release-history.log`. A backup holds your documents' text, so keep the
  folder private and delete old dumps you no longer need.

## Rollback

1. `docker compose stop app`
2. If the new version changed the schema, restore the backup taken before it:
   ```
   docker compose cp backups/<file>.dump db:/tmp/restore.dump
   docker compose exec -T db sh -c 'pg_restore -U "$POSTGRES_USER" -d docassistant --clean --if-exists /tmp/restore.dump'
   ```
3. Start the previous image.
   PowerShell: `$env:APP_VERSION='<previous>'; docker compose up -d`
   macOS or Linux: `APP_VERSION=<previous> docker compose up -d`
4. Run the smoke check.

The first release has no previous image to go back to.

## If a release fails after the deploy

The failure line names the step. The previous image is still on disk, and the backup from step 4 is in
`backups/`.

- **Step 5 or 6:** read `docker compose logs app` for the reason (often a model setting or LM Studio not
  reachable). Fix it and run the release again with `-AllowRebuild`, or roll back as above.
- **Step 7:** the new version runs but the smoke check failed. Check health and the smoke output, then fix and
  release again, or roll back.
- If the script stopped in step 4, it already restarted the old app and said so.

## Moving to a shared host

Only two things change:

- `.env`: point `CHAT_BASE_URL` and `EMBEDDING_BASE_URL` at the model host, and add that host to
  `ALLOWED_MODEL_HOSTS` (exact host names, comma-separated). Startup refuses any other host.
- `docker-compose.yml`: the `ports` line of `app` publishes `127.0.0.1:8080` only. Change it only if other
  machines must reach the API, and put it behind TLS first.

Use a new, long `API_KEY` on a shared host.

## Re-embedding

The embedding model and its dimension are pinned ([ADR 0001](docs/adr/0001-pin-embedding-model.md)). Startup
fails if `EMBEDDING_MODEL` or `EMBEDDING_DIMENSION` doesn't match what the stored chunks were made with.
Changing either means re-embedding every document: back up, delete the documents (or start from an empty
database; a new dimension also needs a new migration for the `vector` column), set the new model, and upload
the PDFs again. Then rerun the evaluation and recalibrate the relevance threshold.

## Architecture decisions

| ADR | Decision |
|---|---|
| [0001](docs/adr/0001-pin-embedding-model.md) | Pin the embedding model and its dimension |
| [0002](docs/adr/0002-current-spring-and-java-line.md) | Build on Spring Boot 4.1, Spring AI 2.0 and Java 21 |
| [0003](docs/adr/0003-runtime-image.md) | Temurin JRE runtime image now, distroless later |
| [0004](docs/adr/0004-filtered-search-scan-limit.md) | Filtered search keeps the HNSW index with a raised scan limit |
| [0005](docs/adr/0005-chat-queue-and-llm-busy.md) | One chat call at a time, and `429 LLM_BUSY` when the wait runs out |
| [0006](docs/adr/0006-pdf-extraction-limits.md) | Limits on PDF extraction, an ingestion watchdog and embedding retries |
| [0007](docs/adr/0007-access-and-operations-pipeline.md) | Access and operations: API key, request IDs, errors, health, API docs |
| [0008](docs/adr/0008-evaluation-module.md) | The evaluation module as a separate Maven project |

## Project layout

| Path | What's there |
|---|---|
| `src/main/java/dev/docassistant/` | `documents` (library and upload API), `ingestion` (extraction, chunking, queue), `index` (pgvector store and search), `answering` (question API, prompt, citations), `gateway` (LM Studio client, allow-list, timeouts), `security` (API key filter), `operations` (health, errors, API docs), `startup` (startup checks) |
| `src/main/resources/db/migration/` | Flyway migrations |
| `evaluation/` | The evaluation runner, its question set and sample PDFs |
| `scripts/` | Smoke, verify, evaluation and release scripts |
| `docs/adr/` | Architecture decision records |
| `samples/` | The sample PDF the smoke check uses |
