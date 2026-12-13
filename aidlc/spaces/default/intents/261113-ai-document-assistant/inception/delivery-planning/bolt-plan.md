# Bolt Plan

A **Bolt** is one build pass over a piece of the work. It ends in something that runs and is checked. Here every Bolt is exactly one Unit of Work (Q2), built one at a time (team practice; units Q3) by the AI developer and reviewed by the owner at each checkpoint.

Inputs: `inception/units-generation/unit-of-work.md`, `unit-of-work-dependency.md`, `unit-of-work-story-map.md`; `inception/contract-design/contract-summary.md`; `inception/requirements-analysis/requirements.md`; `inception/user-stories/stories.md`; `inception/domain-design/components.md`; `inception/practices-discovery/team-practices.md`. Order confirmed in `delivery-planning-questions.md` (Q1–Q3).

**Construction settings:** checkpoints enabled, unit by unit, serial. Base and merge branch `main`, one squash commit per Bolt (team Way of Working). Prerequisite before B1: `git init` with `main`.

## Sequence

| # | Bolt | Unit | Walking skeleton | Stories |
|---|---|---|---|---|
| B1 | Skeleton | u1-skeleton | **Yes**. The **walking skeleton** is a minimal version that runs the whole way through, built first to prove the pieces connect | US1.1, US2.1, US2.2, US4.2, US4.3, US5.6 |
| B2 | Ingestion lifecycle | u3-ingestion-lifecycle | — | US2.3–US2.9, US3.1–US3.3 |
| B3 | Grounded answering | u2-grounded-answering | — | US1.2–US1.8 |
| B4 | Access and operations | u4-access-operations | — | US4.1, US4.4, US5.1, US5.2 |
| B5 | Evaluation | u5-evaluation | — | US5.3 |
| B6 | Release and docs | u6-release-docs | — | US5.4, US5.5 |

This order respects the dependency graph: U3, U2 and U4 depend only on U1, U5 on U2, and U6 on all of them. The runtime builds U1 first, because it is the graph's only root. The order among U3, U2 and U4 is this plan's choice; if Construction offers them in a different order, the owner steers it at the checkpoint.

---

## B1: Skeleton (u1-skeleton): walking skeleton

- **Definition of Done:**
  - `mvnw verify` passes: Spotless, unit tests, Testcontainers integration tests, the JaCoCo 80% floor, and the ArchUnit rules (ModelGateway boundary, package-private internals).
  - The test-first page-mapping and citation tests exist and pass.
  - The startup guards work: the base-URL allow-list, the API key present, the embedding dimension probe.
  - The chat and embedding models are pinned after confirming both load in LM Studio, leaning Qwen2.5-7B-Instruct (4-bit) and nomic-embed-text-v1.5 (768). The model names and dimension are written to `.env.example`, and a short ADR records the embedding-model pin.
  - The startup check refuses to start when the configured embedding model differs from the `embedding_model` stored on existing chunks (Q3 guard).
  - The Construction Verification Command passes against live LM Studio.
- **Confidence hypothesis:** the Docker container reaches LM Studio on the host. The chosen embedding model's real dimension matches the pgvector column. One uploaded public PDF is chunked per page and answers a known question with the correct document and page, within a plausible latency (a first latency reading, not yet the p95 target).
- **Expected demo:** `docker compose up -d --build`, then `scripts/smoke.ps1`. The script uploads a sample PDF, polls until `ready`, asks one known question, and prints the answer with a citation to the expected file and page.

## B2: Ingestion lifecycle (u3-ingestion-lifecycle)

- **Definition of Done:**
  - Upload validation works: 415, 400, and 413 at 50 MB with the multipart limits raised.
  - Duplicate rejection works under concurrency, through the partial unique index on the hash.
  - Every failure reason is produced by its own fixture PDF: `NO_EXTRACTABLE_TEXT`, `UNREADABLE_PDF`, `EMBEDDING_UNAVAILABLE`, and `INTERRUPTED` after a restart.
  - Embedding retries happen on connection errors only, and the concurrency limit holds.
  - List, delete-with-chunks in one transaction, and cancel during processing all work.
  - `mvnw verify` is green, and the skeleton smoke still passes.
- **Confidence hypothesis:** stored chunks exist only for `ready` documents, under every failure, delete and restart path, so later answering tests can trust the real stored data. An 800-page PDF ingests without exhausting memory (first measurement for NFR6 and ADR-002's in-memory batch).
- **Expected demo:** upload a scanned PDF (fails with `NO_EXTRACTABLE_TEXT`), a duplicate (409), and an 800-page sample (reaches `ready`). Restart the stack mid-ingestion and see `INTERRUPTED`. Delete a document and see its chunks gone.

## B3: Grounded answering (u2-grounded-answering)

- **Definition of Done:**
  - The citation validation tests were written first and pass: unknown labels dropped, duplicates merged, no valid citation → not-found.
  - The threshold gives the not-found response without calling the model.
  - Scoped questions work with iterative scans, and an unknown ID returns 400.
  - The empty-library message, question validation and prompt-injection fixtures work.
  - LM Studio down or slow → `LLM_UNAVAILABLE` (503), with separate timeouts and no retry on timeout.
  - Tests run against real chunks ingested through B2's pipeline (Q1 rationale).
  - `mvnw verify` is green.
- **Confidence hypothesis:** with the chosen local model, answers either cite real retrieved chunks or decline. A threshold tuned from logged scores separates answerable from unanswerable sample questions.
- **Expected demo:** ask an answerable question (cited answer), an unanswerable one (not-found), a question scoped to one document, and a question with LM Studio stopped (503).

## B4: Access and operations (u4-access-operations)

- **Definition of Done:**
  - The API key filter is in place with constant-time comparison, and the exemptions are exactly health and the docs pages.
  - Swagger UI works with key entry.
  - Health reports the database and LM Studio.
  - Request IDs appear in all log lines, and log-safety tests prove no question or chunk text is logged.
  - The central `ProblemDetail` handler covers the full error catalogue (C2), including 400 field errors and 500.
  - The Compose port is bound to 127.0.0.1.
  - `mvnw verify` is green.
- **Confidence hypothesis:** the service is safe to leave running on the laptop. Only key holders reach data, and logs are safe to share when debugging.
- **Expected demo:** a call without a key gets 401. Swagger UI loads, and calls succeed once the key is entered. Health shows LM Studio down when it is stopped. A log excerpt shows IDs and scores but no text.

## B5: Evaluation (u5-evaluation)

- **Definition of Done:**
  - Public sample PDFs and the evaluation set are committed: about 20 answerable questions (each with expected document and page) and about 5 unanswerable ones.
  - The on-demand runner reads the URL and key from the environment and reports per-question results, p95 latency, and pass or fail against NFR1, NFR3 and NFR4.
  - It is excluded from `mvnw verify`.
- **Confidence hypothesis:** on the reference laptop, 95% of answers return within 15 s, every answered question cites its expected page, all unanswerable questions are declined, and at least 18 of about 20 are answered. If not, the report shows which lever to pull: model, top K, threshold or chunk size.
- **Expected demo:** run the evaluation command against the live stack and read the report.

## B6: Release and docs (u6-release-docs)

- **Definition of Done:**
  - The release script runs verify → `pg_dump` backup → `docker compose up -d --build` → smoke, stopping at the first failure.
  - Versioned image tags are used.
  - `.env.example` documents every setting.
  - The README covers setup, the API, the evaluation command, moving to a shared host, the re-embedding note and the ADRs.
  - A fresh-checkout run following the README passes the smoke check.
- **Confidence hypothesis:** a teammate, or the owner on a new host, can install, release and roll back from the README alone.
- **Expected demo:** run the release script end to end and tag `v0.1.0`.
