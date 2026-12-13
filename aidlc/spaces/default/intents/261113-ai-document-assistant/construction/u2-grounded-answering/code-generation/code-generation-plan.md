# Code Generation Plan: u2-grounded-answering

## Summary

- Builds: correctness-first answering — relevance threshold and honest not-found, test-first reply interpretation (label grammar, `NOT_FOUND` decline, invalid-label stripping), scoped questions with iterative scans, validation and error codes, a one-at-a-time chat queue (`429 LLM_BUSY`), and a 10 s question-embedding timeout
- Touches: `src/main/java/dev/docassistant/{answering,gateway,index,documents,operations}/**`, `src/main/resources/application.yml`, `.env.example`, `docs/adr/0004-*.md`, `docs/adr/0005-*.md`, and tests under `src/test/java/dev/docassistant/**`
- Tests: about 75 new or changed tests. Reply interpretation and citations are written first. Unit tests per component, and Testcontainers integration tests for scoped search at about 20,000 chunks and the question flow. Log-safety and injection tests are extended

Inputs:
- `construction/u2-grounded-answering/functional-design/`: `functional-spec.md` (WF-A, WF-B, WF-C), `rules.md` (BR6.1–BR10.1) and `entities.md`.
- `construction/u2-grounded-answering/nfr-requirements/`: all six files.
- `construction/u2-grounded-answering/nfr-design/`: all six files (ADR-011, the chat bulkhead and the label grammar).
- `inception/contract-design/contract-summary.md` (C1–C3), `inception/units-generation/unit-of-work.md` (U2) and `inception/requirements-analysis/requirements.md` (FR4, FR6.4, NFR12).
- Infrastructure design was skipped for this Unit, because it adds no infrastructure.
- Stories: US1.2–US1.8.

**Testing order (team Testing Contract, custom):** the reply interpreter and the citation changes get failing tests first (Steps 2–3). Every other layer is implemented first, then its tests are written and run.

**Review notes carried into this plan:**
- From the functional-design, NFR-requirements and NFR-design reviews:
  - the readiness lookup on DocumentLibrary (Step 6);
  - the closed label grammar, and how mixed brackets are handled (Step 2);
  - the exact `NOT_FOUND` token rule (Step 2);
  - truncated replies (Steps 2 and 4);
  - re-sorting by score after the relaxed-order scan (Step 7);
  - code-point length (Step 8);
  - the 64 KB body cap (Step 8);
  - the pinned retry numbers (Step 4);
  - `429` in the API contract (Step 10).
- **Mixed brackets.** A bracket counts as a label bracket when every comma-separated item has the form `S` or `s` followed by digits. Inside such a bracket, an item is a *valid* label only when it is `S<k>` with no leading zero and `1 ≤ k ≤ n`. Every other item is invalid and is stripped. So `[S1, S0]` becomes `[S1]`, and `[S1, foo]` is left untouched as plain text.

## Steps

- [x] **Step 1: Runner readiness.** Run `.\mvnw.cmd -q test -Dtest=CitationAssemblerTest,PromptBuilderTest -Dsurefire.failIfNoSpecifiedTests=false` on the current code. It must pass before the first Red step, and its result goes in the summary.

- [x] **Step 2: Reply interpretation, tests first (Red)** (US1.2, US1.3, US1.7; BR8.2–BR8.6; NFR3.2, NFR3.3, NFR3.6, NFR12.10; AC1.2.2, AC1.2.3, AC1.3.1–AC1.3.3)
  - Write `answering/ReplyInterpreterTest`, table-driven, with n = 3 sources:
    - **Valid labels.** `[S2]`, `[s2]`, `[S1, S3]`, `[S1,S3]` and `[ S2 ]` are labels.
    - **Not labels.** `(S2)`, a bare `S2`, `[S 2]`, `[Source 2]` and `[S2a]` are left as text.
    - **Invalid items in a label bracket.** `[S0]`, `[S01]` and `[S9]` are invalid and stripped. In a mixed bracket only the invalid item goes (`[S1, S9]` → `[S1]`), and a bracket left empty is dropped.
    - **Decline token.** `NOT_FOUND` alone, `NOT_FOUND.` and `(NOT_FOUND)` are declines. `not_found`, `Not_Found`, `NOT_FOUNDATION` and `X_NOT_FOUND` are not. A reply with valid labels plus `NOT_FOUND` is a decline.
    - **Not-found reasons.** No valid label gives `no_valid_label`. A reply that is only `[S2]` gives `blank_reply`. Empty or whitespace text gives `blank_reply`. Finish reason `length` gives `truncated`. A missing finish reason counts as complete.
    - **Order.** Valid labels come out in first-reference order without duplicates. The cleaned text keeps valid markers exactly. The invalid-label count is right.
  - Update `answering/CitationAssemblerTest`. Lower-case `[s2]` is now a valid label (NFR3.3 supersedes the u1 test case). Citations are built from the interpreter's valid-label list in first-reference order, one per label.
  - Run `.\mvnw.cmd -q test -Dtest=ReplyInterpreterTest,CitationAssemblerTest -Dsurefire.failIfNoSpecifiedTests=false` and record the failing output.

- [x] **Step 3: Reply interpretation implementation (Green)**
  - Add `answering/ReplyInterpreter`, a package-private pure function, and its `Interpretation` record: outcome, reason, cleaned text, valid labels and invalid count. It uses two precompiled patterns, one for label brackets and one for the token with no letter, digit or underscore on either side.
  - Change `CitationAssembler` to take the valid-label list instead of re-parsing text.
  - Re-run the Step 2 command until it is green.

- [x] **Step 4: Model gateway changes** (US1.8; BR9.1, BR9.2; NFR12.6–NFR12.8, NFR12.10; reliability-design §1–§3)
  - Add to `ModelGatewayProperties`:
    - `queryEmbeddingTimeout`: default `10s`, env `MODEL_QUERY_EMBEDDING_TIMEOUT`;
    - `chatQueueWait`: default `20s`, env `MODEL_CHAT_QUEUE_WAIT`.
  - The existing values stay pinned: `maxRetries=2`, `initialBackoff=200ms`, `maxBackoff=400ms`.
  - Interface changes in `ModelGateway`:
    - `float[] embedQuery(String text)`, with its own HTTP client: 5 s connect, 10 s read, same retry policy.
    - `ChatReply chat(String system, String user)` replaces `String chat(...)`. The record `gateway.ChatReply(String text, Optional<String> finishReason)` is public.
  - `LmStudioModelGateway`:
    - A fair `Semaphore(1, true)` around the chat call. `tryAcquire(chatQueueWait)`; the permit is released in `finally`; an interrupt is restored and treated as busy.
    - The chat read timeout starts after the permit is acquired.
    - A new public `gateway.ModelBusyException` (code `LLM_BUSY`).
    - `ModelUnavailableException` gains `Kind {TIMEOUT, CONNECTION, HTTP_STATUS, MALFORMED}`. The SDK's own exception messages are never put in our messages.
  - Update every caller of `chat` and `embed`, plus `support/FakeModelGateway`, which gains configurable `embedQuery` and `ChatReply` behaviour and call counters.
  - Extend `gateway/ModelGatewayTest` against the JDK `HttpServer` stub:
    - `embedQuery` times out at its own short configured timeout, not the batch timeout.
    - `finishReason` `length` is returned.
    - Two concurrent chats: the second waits and then succeeds.
    - With a 100 ms queue wait, a waiting chat gets `ModelBusyException`.
    - The permit is released after a chat timeout.
    - Arrival order is kept.
    - Each failure kind is mapped.

- [x] **Step 5: Error catalogue and problem rendering** (US1.6, US1.8; FR6.4; contract C2; security-design §5, §8)
  - Add to `operations/ErrorCode`:
    - `INVALID_QUESTION` (400)
    - `UNKNOWN_DOCUMENT_IDS` (400)
    - `MALFORMED_REQUEST` (400)
    - `LLM_BUSY` (429)
  - Fixed titles and details only. `CatalogueException` gains optional problem properties (`unknownDocumentIds`) and a detail override built only from limits and field names.
  - `ProblemHandler`:
    - Adds the `Retry-After: 5` header for `LLM_BUSY`.
    - Maps `HttpMessageNotReadableException` and type mismatches to `MALFORMED_REQUEST`.
    - Maps bean-validation failures on the question request to `INVALID_QUESTION`, naming the field.
    - Never renders the exception message.
  - Extend `operations/ProblemHandlerTest`, one case per new code: the header, the property, and no stack trace, class name or question text in the body.

- [x] **Step 6: Readiness lookup on DocumentLibrary** (US1.4, US1.5; BR7.1–BR7.3; NFR6.5; contract C3 addition)
  - Public `DocumentLibrary.existingIds(Set<UUID>)`, already in C3 and added here if it is missing.
  - `readyIds(Set<UUID>)` and `allReadyIds()`, backed by `DocumentRepository` primary-key and status queries over the existing `documents` table. No schema change.
  - Extend `documents/DocumentLibraryTest` and add `documents/DocumentReadinessIT`:
    - a mix of pending, processing, ready and failed documents;
    - unknown IDs;
    - an empty input set.

- [x] **Step 7: Scoped search with iterative scans** (US1.4; BR7.4; NFR1.6, NFR6.4; ADR-011)
  - `KnowledgeIndex.search(float[] query, int topK, Set<UUID> readyIds)` replaces the `Optional` filter. An empty set returns an empty list with no query.
  - `JdbcKnowledgeIndex.search` runs in a read-only `TransactionTemplate` that issues:
    - `SET LOCAL hnsw.iterative_scan = relaxed_order`;
    - `SET LOCAL hnsw.max_scan_tuples = :maxScanTuples`;
    - `SET LOCAL hnsw.ef_search = :efSearch`.
  - The query is an inner `ORDER BY distance LIMIT :topK` over `document_id = ANY(:ids)` with an outer `ORDER BY distance`. The score is `1 − distance`, which can be negative and is compared as is.
  - New `answering.search.max-scan-tuples` (200000) and `answering.search.ef-search` (100) properties are passed in by the caller.
  - Update `StartupChecks`, `QuestionAnswering` and every other caller.
  - Extend `index/KnowledgeIndexIT`:
    - **Scale and filter.** Seed about 20,000 chunks across about 40 documents, with a 6-chunk target document. A one-document filter returns exactly 5 rows, all from the target, in non-increasing score order.
    - **Index use.** `EXPLAIN` on the same query in the same session shows the HNSW index.
    - **Leak check.** The `SET LOCAL` values do not leak to the next statement on the connection.
    - **Edge case.** An empty ID set returns no rows.

- [x] **Step 8: Request validation and size cap** (US1.6; BR6.1–BR6.5; NFR7.4; security-design §5)
  - `QuestionRequest(String question, List<UUID> documentIds)` with `@NotBlank` on `question`. Its `toString` prints lengths and counts only.
  - New `answering/QuestionValidator`:
    - question at most 2,000 code points before `strip()`, and not blank after it;
    - `documentIds`, when present, non-empty, duplicates merged, at most `maxDocumentIds`.
    - It throws `InvalidQuestionException(INVALID_QUESTION)` with field and limit details only.
  - New `answering/QuestionBodyLimitFilter`, a servlet filter on `POST /api/v1/questions`:
    - It rejects a `Content-Length` over 64 KB.
    - It wraps the body in a reader bounded to 64 KB, so a chunked request with no length is cut off too.
    - It answers `400 MALFORMED_REQUEST` through the same problem body.
  - Write `answering/QuestionValidatorTest`:
    - the question at 2,000 and 2,001 code points, including a surrogate-pair emoji;
    - blank and Unicode-whitespace questions;
    - `[]`;
    - duplicates;
    - 100 and 101 IDs.
  - Write `answering/QuestionBodyLimitFilterTest`: at the limit, over the limit, and chunked without a length.

- [x] **Step 9: Answering flow** (US1.2–US1.5, US1.7, US1.8; WF-A; BR7.1–BR7.6, BR8.1, BR8.7, BR9.1, BR9.3, BR10.1; NFR1.4, NFR1.5, NFR12.9; observability-design §1)
  - `AnsweringProperties` gains:
    - `relevanceThreshold`: default `0.55`, env `ANSWERING_RELEVANCE_THRESHOLD`, range 0–1;
    - `maxDocumentIds`: default 100;
    - a `topK` range check of 1–20;
    - `search.maxScanTuples` and `search.efSearch`.
  - New `answering/ScopeResolver`:
    - unknown IDs → `UnknownDocumentIdsException` carrying the IDs;
    - otherwise the ready-ID set, which may be empty.
  - `QuestionAnswering` follows WF-A:
    - validate, then resolve the scope (empty means the no-searchable answer);
    - `embedQuery`, then search, then apply the threshold (none means not-in-documents);
    - build the prompt, then chat, then `ReplyInterpreter`, then citations.
    - `ModelUnavailableException` propagates as `LLM_UNAVAILABLE` and `ModelBusyException` as `LLM_BUSY`.
    - It logs `retrieval.source`, `retrieval.below_threshold`, `question.completed`, `question.failed` and `question.rejected` with IDs, scores, counts and timings only.
    - `Answer` gains the internal `outcome` and `reason`.
    - `NO_SEARCHABLE_MESSAGE` is a constant.
  - `PromptBuilder`:
    - The system prompt adds the exact `NOT_FOUND` instruction.
    - Delimiter escaping becomes case-insensitive and tolerant of spaces (`< source`, `</ SOURCE`).
  - Extend `answering/QuestionAnsweringTest` with the counting fake gateway:
    - gateway calls per outcome: 0/0, 1/0 and 1/1;
    - the threshold boundary at exactly 0.55;
    - a decline gives the fixed message and none of the model's text;
    - `[S9]` only gives not-found;
    - the scoped call passes only ready IDs;
    - an all-processing filter gives the no-searchable answer;
    - unknown IDs raise the error before any model call;
    - an always-failing gateway: blank question → `400`, unknown → `400`, no-searchable → `200`, and a question that needs embedding → `503`;
    - busy → `429` exception;
    - truncated → not-found.
  - Extend `answering/PromptBuilderTest`: the `NOT_FOUND` instruction is present, and escaping covers mixed-case and space variants.

- [x] **Step 10: Endpoint** (US1.6, US1.8; contract C1)
  - `QuestionController` passes `documentIds` through. Both answered and not-found return `200`.
  - The `429` response is added to the endpoint's documented responses in the controller Javadoc, so u4's springdoc annotations pick it up. The C1 contract addition (`429 LLM_BUSY` on `POST /api/v1/questions`) is listed in `code-summary.md`.
  - Extend `answering/QuestionControllerTest` (MockMvc):
    - `400 INVALID_QUESTION` naming `question`;
    - `400` stating the 2,000 limit;
    - `400 MALFORMED_REQUEST` for broken JSON and a non-UUID ID, with no stack trace;
    - `400 UNKNOWN_DOCUMENT_IDS` with the `unknownDocumentIds` property;
    - `429` with `Retry-After: 5`;
    - `503 LLM_UNAVAILABLE`;
    - `200` answered and `200` not-found shapes;
    - no `score` field anywhere.

- [x] **Step 11: Integration and safety tests** (US1.4, US1.5, US1.7; AC1.4.1, AC1.4.4, AC1.5.1, AC1.5.2, AC1.7.1; NFR8.6, NFR8.10)
  - New `QuestionFlowIT` (Testcontainers pgvector, with a fake gateway that returns deterministic vectors):
    - documents A and B are `ready`, and `documentIds:[A]` gives citations only from A;
    - a `processing` document in the filter is not searched and raises no error;
    - an empty library gives the no-searchable answer;
    - only `failed` documents gives the same answer;
    - unknown IDs give `400`.
  - New `PromptInjectionIT`, with a *compromised* fake model that obeys an instruction planted in a chunk:
    - when it answers with no labels or with `[S9]`, the response is not-found with no model text;
    - when it answers with a valid label, the citation comes from stored metadata.
  - Extend `LogSafetyIT` at DEBUG:
    - sentinel question, chunk and model reply;
    - every u2 outcome: answered, below-threshold, declined, no valid label, truncated, `503`, `429` and each `400`;
    - no sentinel appears in any log line or response `detail`.

- [x] **Step 12: Configuration and decision records** (NFR11; ADR-011; reliability-design §2)
  - `application.yml` binds the new settings from environment variables with the defaults above.
  - `.env.example` (created by u1) adds, with comments:
    - `MODEL_QUERY_EMBEDDING_TIMEOUT=10s`
    - `MODEL_CHAT_QUEUE_WAIT=20s`
    - `ANSWERING_RELEVANCE_THRESHOLD=0.55`
    - `ANSWERING_TOP_K=5`
    - `ANSWERING_MAX_DOCUMENT_IDS=100`
    - `ANSWERING_SEARCH_MAX_SCAN_TUPLES=200000`
    - `ANSWERING_SEARCH_EF_SEARCH=100`
  - `docs/adr/0004-filtered-search-scan-limit.md` (ADR-011), which records exact search for filters as the fallback.
  - `docs/adr/0005-chat-queue-and-llm-busy.md`: one chat at a time, and `429` against `503`.

- [x] **Step 13: Full build.** Delete the stray `CON` file in the project root first. It is a Maven classpath dump left by the u1 build, not a source file. Then run `.\mvnw.cmd spotless:apply`, then `.\mvnw.cmd verify`. Formatting, every unit and integration test, ArchUnit and the 80% JaCoCo floor must all pass. Record the counts and the coverage in `code-summary.md`. The live check (`scripts/verify-unit.ps1`) runs at the Unit checkpoint.

## Story Traceability

| Story | Steps |
|---|---|
| US1.2 Honest not-found | 2, 3, 9, 11 |
| US1.3 Valid citations only (test-first) | 2, 3, 9 |
| US1.4 Scoped questions | 6, 7, 9, 11 |
| US1.5 Empty library | 6, 9, 11 |
| US1.6 Validation errors | 5, 8, 10 |
| US1.7 Injection resistance | 2, 9, 11 |
| US1.8 LM Studio down → 503 | 4, 5, 9, 10 |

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
