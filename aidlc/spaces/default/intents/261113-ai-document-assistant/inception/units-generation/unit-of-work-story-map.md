# Story-to-Unit Map

Stories: `inception/user-stories/stories.md`. Units: `unit-of-work.md`.

## Story Map

| Story | Unit ID | Directory | Notes |
|---|---|---|---|
| US1.1 | U1 | u1-skeleton | Skeleton answer path with citations (test-first) |
| US1.2 | U2 | u2-grounded-answering | Threshold and not-found |
| US1.3 | U2 | u2-grounded-answering | Citation validation (test-first) |
| US1.4 | U2 | u2-grounded-answering | Scoped questions, iterative scans |
| US1.5 | U2 | u2-grounded-answering | Empty library |
| US1.6 | U2 | u2-grounded-answering | Question validation |
| US1.7 | U2 | u2-grounded-answering | Prompt-injection resistance |
| US1.8 | U2 | u2-grounded-answering | LM Studio down or slow → 503 |
| US2.1 | U1 | u1-skeleton | Upload returns ID at once |
| US2.2 | U1 | u1-skeleton | Status to ready, page-bound chunks (test-first) |
| US2.3 | U3 | u3-ingestion-lifecycle | Non-PDF or empty |
| US2.4 | U3 | u3-ingestion-lifecycle | Size limit |
| US2.5 | U3 | u3-ingestion-lifecycle | Duplicates |
| US2.6 | U3 | u3-ingestion-lifecycle | No extractable text |
| US2.7 | U3 | u3-ingestion-lifecycle | Unreadable PDF |
| US2.8 | U3 | u3-ingestion-lifecycle | Embedding retries and concurrency |
| US2.9 | U3 | u3-ingestion-lifecycle | Restart recovery |
| US3.1 | U3 | u3-ingestion-lifecycle | List documents |
| US3.2 | U3 | u3-ingestion-lifecycle | Delete with chunks |
| US3.3 | U3 | u3-ingestion-lifecycle | Cancel during processing |
| US4.1 | U4 | u4-access-operations | API key filter and exemptions |
| US4.2 | U1 | u1-skeleton | Startup refusal on unsafe config |
| US4.3 | U1 | u1-skeleton | Embedding dimension check |
| US4.4 | U4 | u4-access-operations | Swagger UI |
| US5.1 | U4 | u4-access-operations | Health |
| US5.2 | U4 | u4-access-operations | Request IDs and log safety |
| US5.3 | U5 | u5-evaluation | Evaluation set and runner |
| US5.4 | U6 | u6-release-docs | Release script and smoke |
| US5.5 | U6 | u6-release-docs | README and moving hosts |
| US5.6 | U1 | u1-skeleton | Confidentiality boundary (ArchUnit plus allow-list tests) |

## Cross-Cutting Rows

- **US2.2 / US1.1:** U1 builds the happy path. U2 and U3 extend the same code paths without re-owning the stories.
- **US5.6 / US4.2:** the ModelGateway boundary is created in U1. Any Unit that adds model calls must keep the ArchUnit rule green.
- **Error responses (FR6.4):** defined as typed errors in U2 and U3, rendered centrally in U4.

## Implementation Order Within Each Unit

- **U1:** scaffold and build plugins → schema migrations → ModelGateway (allow-list check) → test-first page extraction and chunking → KnowledgeIndex (dimension check, store, search) → DocumentLibrary upload, status and atomic ready → test-first citation building → minimal answering → Compose and smoke script.
- **U2:** test-first citation validation → threshold and not-found → scoped search with iterative scans → validation and empty library → prompt delimiting and injection tests → 503 mapping.
- **U3:** upload validation and multipart limits → content-hash duplicates → failure reasons → retries on connection errors → concurrency limit → restart recovery → list → delete in one transaction → cancel during processing.
- **U4:** error-code catalogue and central handler → API key filter and exemptions → request IDs and log-safety tests → health → springdoc and Swagger UI → Compose localhost binding.
- **U5:** sample PDFs and question set → runner client → scoring and latency report.
- **U6:** `.env.example` → release script → README with ADRs.

## Coverage Verification

- All 30 stories (US1.1–US5.6) are assigned to exactly one Unit.
- Every Unit has rows: U1 (6), U2 (7), U3 (10), U4 (4), U5 (1), U6 (2).
