# Code Generation Plan: u5-evaluation

## Summary

- Builds: the on-demand evaluation command.
  - **A separate Maven project** in `evaluation/` that the root build never sees.
  - **Samples and cases:** four small authored sample PDFs, a 20 + 5 question case file and one warm-up question, with an offline check that every expected page really holds its answer.
  - **The runner:** uploads the samples (or reuses them), asks every question one at a time limited to those samples, scores each citation, works out p95 latency, and prints a pass or fail against NFR1, NFR3 and NFR4.
  - **Run scripts:** `scripts/evaluate.ps1` and `scripts/evaluate.sh`.
- Touches:
  - `evaluation/**` (new project, sources, tests, committed samples and case file)
  - `scripts/evaluate.ps1`, `scripts/evaluate.sh` (new), `scripts/verify-unit.ps1` (one added step)
  - `.dockerignore`, `.env.example` (small additions), `docs/adr/0008-evaluation-module.md` (new)
  - The service's `src/`, root `pom.xml` and `Dockerfile` are not changed.
- Tests: about 90 tests in the module, plain unit tests against a fake service built from the JDK's own HTTP server. The scoring and percentile tests are written first. No Docker, database or LM Studio is needed to run them. The real proof is one live run of the evaluation command at the end.

Inputs:
- `construction/u5-evaluation/functional-design/`: `functional-spec.md`, `rules.md` (BR20.1 to BR25.2) and `entities.md` (Q1 A, Q2 B, Q3 A, Q4 A).
- `construction/u5-evaluation/nfr-requirements/` (`security-requirements.md`, `tech-stack-decisions.md`), `nfr-design/` (`security-design.md`, `logical-components.md`) and `infrastructure-design/cicd-pipeline.md`.
- `inception/contract-design/contract-summary.md` (C1, C2), `inception/units-generation/unit-of-work.md` (U5) and `inception/requirements-analysis/requirements.md` (FR9.1, FR9.2, NFR1 to NFR12).
- Story: US5.3 (AC5.3.1 to AC5.3.3).

**Testing order (team Testing Contract, custom).** The owner chose test-first for citation and page-mapping logic. The service's own logic of that kind lives in u1 and u2. The evaluation's scorer is the logic that decides whether a citation is right, so this plan applies the same rule to it (NFR9.3): the tests for `CitationScorer`, `Percentiles` and `VerdictCalculator` are written and shown failing in Step 2, before their code in Step 3. Every other layer is implemented first and then tested.

**Review notes carried into this plan.** All three design reviews ended READY with follow-ups. Each one lands here:

| From | Finding | Resolved in |
|---|---|---|
| NFR design, Major | The JDK client's request timeout only covers the wait for headers, so a stalled body would outlast the limit | Step 6: one deadline covers sending and the whole bounded body read; the exchange runs as one task that is cancelled at the deadline; tests for a stall before the headers and in the middle of the body |
| Infrastructure design, Major | Nothing gates the module's own `verify` | Step 10: `scripts/verify-unit.ps1` gains a mandatory step that runs `mvnw -f evaluation/pom.xml verify`; Step 11 records in the ADR that the u6 release script must do the same |
| Functional design, Minor | Warm-up question is not validated | Step 4: `CaseFile` validates it with the same limits as a case |
| Functional design, Minor | PDF text normalisation | Step 4: whitespace and line breaks collapse to single spaces, a soft hyphen is removed, and text is compared case-sensitively |
| Functional design, Minor | Citation file name versus document id | Step 3: the scorer compares document ids; the run maps each sample to its id from the session entries; a cited id outside the run is `WRONG_CITATION` and prints as `other-document` |
| Functional design, Minor | Upload timeout, lost upload response, crash exit status | Steps 6, 7 and 8: 30 s limit on uploads, a lost response stops the run, a crash exits with `2` |
| NFR requirements, Minor | PDFBox version not fixed | Step 1: read the version the service resolves and pin it |
| NFR requirements, Minor | `.dockerignore` claim | Step 10 adds the entry |
| NFR requirements, Minor | Request ID form for calls without a case id; overhead bound | Step 6 (forms in security-design section 4); Step 8 (the timing test uses a fake clock for the arithmetic and a generous wall-clock tolerance for the one real-delay check) |
| NFR design, Minor | Could-not-run line owner; warm-up row; `READY_TIMEOUT` owner | Step 8: `TopLevelGuard` prints the line; the warm-up failure is handled in `QuestionRunner`; `LibrarySession` owns the wait |
| Infrastructure design, Minor | The run scripts' build skips tests; the key scan covers `scripts/evaluate.*` | Step 10 and Step 9 |

**Deviations from the design documents, decided here:**
- **Settings in seconds.** `READY_TIMEOUT` and `QUESTION_TIMEOUT` are whole numbers of seconds (for example `600`), since the design says only "a duration". The functional spec's defaults (600 and 90) and minimums (30 and 20) are unchanged.
- **Mandatory module verify at the unit checkpoint.** The design left this open; the plan decides it (Step 10).
- **Fixed PDF identity.** To make the generated PDFs byte-identical (NFR12.21), the generator sets a fixed document ID and writes no dates; a test proves it.

## Sample set and cases (authored in Step 5)

Everything is invented by the project: fictional places, people, numbers and rules, so there is no third-party text and no confidential content. Each answerable case rests on one fact that appears on exactly one page of exactly one sample. Each sample's authored text is committed beside its PDF.

| Sample file | Topic | Pages | Answerable cases |
|---|---|---|---|
| `community-garden-handbook.pdf` | running a neighbourhood garden | 6 | 5 |
| `home-energy-guide.pdf` | saving energy at home | 6 | 5 |
| `library-visitor-guide.pdf` | using a small city library | 5 | 5 |
| `trail-safety-notes.pdf` | day-hike safety | 5 | 5 |

- Cases `E01` to `E20` are answerable (expected sample and page, plus a fact phrase). Cases `U01` to `U05` are unanswerable: each asks about something close to a sample's subject whose answer is in none of them, and its fact phrase must appear on no page of any sample.
- The question set uses plain wording that does not repeat the fact phrase word for word, so retrieval has to match meaning, not letters.
- One warm-up question is about a sample but is not one of the 25.

## Steps

- [x] **Step 1: Module skeleton and runner readiness** (NFR9.2, NFR10.2, BR25.1; tech-stack-decisions "Decisions")
  - Find the PDFBox version the service resolves: `.\mvnw.cmd -q dependency:tree "-Dincludes=org.apache.pdfbox"` at the root. Pin that version in the module.
  - `evaluation/pom.xml`: its own project, Java 21, the Spring Boot 4.1.2 bill of materials imported for versions only, no Spring runtime. Dependencies: Jackson, PDFBox (pinned), JUnit 5 and AssertJ (test). Plugins at the same versions as the root build: compiler, Surefire, JaCoCo (80% line floor on the check goal), Spotless (palantir-java-format), Maven Shade (one runnable jar, `Main-Class` set). JaCoCo exclusions, if any, are listed in the pom with the reason (only `EvaluationMain` and the `main` of `SampleGenerator`).
  - Do not edit the root `pom.xml`. It has no `<modules>` and must stay that way.
  - Runner readiness: `.\mvnw.cmd -f evaluation/pom.xml -q compile` must succeed on an empty source tree plus the package placeholder files; this command and the test commands go in `unit-test-instructions.md`.

- [x] **Step 2: Scoring tests first** (NFR3.7, NFR4.1, NFR1.15, NFR9.3; BR22.2, BR22.3, BR23.2, BR24.1 to BR24.4)
  - Write `CitationScorerTest` (table-driven, one row per combination of NFR3.7: match; match plus neighbouring page of the same document; match plus another document; wrong page only; another document only; no citation; declined; error, timeout and unreadable body; unknown response fields; an unanswerable case in each of declined, answered and error), `PercentilesTest` (25 known values give the 24th, 13th and 25th; unsorted input; ties; a value of 15.004 s is not within 15.0), and `VerdictCalculatorTest` (NFR4 at 17, 18 and 19; wrong citations count as answered for NFR4 but fail NFR3; an unanswerable `ERROR` fails NFR3; an answerable `ERROR` or `DECLINED` does not breach NFR3; the overall verdict needs all three).
  - The types the tests need (`Outcome`, `Citation`, `AnswerView`, `CaseResult`, `Verdict`) exist only as empty signatures. Run `.\mvnw.cmd -f evaluation/pom.xml -q test "-Dtest=CitationScorerTest,PercentilesTest,VerdictCalculatorTest"` and record the **failing output** in the plan's note for this step before Step 3.

- [x] **Step 3: Scoring implementation** (BR22.2, BR22.3, BR23.2, BR24.1 to BR24.4; NFR1.15, NFR4.1)
  - `scoring` package: `CitationScorer` (document id and page compared as in BR22.2), `Percentiles` (nearest rank, unrounded comparison), `VerdictCalculator` (three checks, overall verdict, the names of failing checks). Pure code, no I/O.
  - Run the same command: all three test classes pass (Green). Refactor while green.

- [x] **Step 4: Cases, samples and the offline data check** (BR20.1, BR20.2, BR20.3, BR20.4; NFR3.8, NFR12.21, NFR2.8)
  - `cases` package: `EvaluationCase`, `WarmUpQuestion`, `CaseFile` (reads the JSON case file from the class path; checks BR20.1 and validates the warm-up with the same limits; an error names the case id and the broken condition, never the question text).
  - `samples` package: `SampleSet` (the four sample names and their classpath locations), `SampleGenerator` (writes each PDF from its authored text source: one page per text block, fixed fonts and sizes, a fixed document ID and no dates, so output bytes never change), `SampleTextCheck` (reads each page's text with PDFBox, normalises whitespace and removes soft hyphens, and proves every fact phrase against its page by BR20.3).
  - Tests with small fixture samples built in a temp folder: `CaseFileTest` (each BR20.1 condition fails with the case id and no question text), `SampleTextCheckTest` (a phrase on the wrong page, on two pages, missing, and an unanswerable phrase that is present), `SampleGeneratorTest` (two generations are byte-identical; text extracted from a generated page equals its source block; page count equals the number of blocks).

- [x] **Step 5: Author the data** (FR9.1, BR20.1 to BR20.3; NFR2.8, NFR3.8, NFR12.21)
  - Write the four authored text sources (`evaluation/src/main/resources/samples/<name>.txt`, pages separated by a line of five equals signs), run `SampleGenerator` to write the four PDFs next to them, and write `evaluation/src/main/resources/evaluation/cases.json` with 20 answerable cases, 5 unanswerable cases and the warm-up question, as in "Sample set and cases" above.
  - To regenerate: `java -cp evaluation/target/evaluation-runner.jar dev.docassistant.evaluation.samples.SampleGenerator evaluation/src/main/resources/samples` after Step 1's package. Record the exact command in the code summary.
  - `SampleDataTest` over the real committed data: `CaseFile` accepts the set, `SampleTextCheck` passes for all 25 cases, every PDF has 4 to 12 pages, no two samples share content, a fresh generation equals each committed PDF byte for byte.
  - Review the text once for confidential, real or third-party content before moving on; the code summary records the result.

- [x] **Step 6: The service client** (BR21.1, BR21.5, BR22.4; NFR2.7, NFR7.18, NFR7.19, NFR8.23, NFR11.2, NFR12.19, NFR12.20)
  - `client` package: `ApiKey` (masked text form), `ServiceClient` built once from the base address and key: the JDK `HttpClient` with redirects off and a 5-second connect limit; exactly five operations (list documents, upload, get document, delete document, ask question) returning small result types that hold only what the run needs (status, ids, `answered`, citation `documentId` and `page`, the Problem Details `code`, the response `X-Request-Id`), never free text.
  - **One deadline for the whole exchange.** Each call runs as one task: send, then read the body through a reader that stops at 1 MiB. The task is cancelled, and its stream closed, when the call's limit passes: 5 s to connect, 30 s for list, upload, status and delete, and `QUESTION_TIMEOUT` for a question. A cancelled call returns `CLIENT_TIMEOUT`. A body over 1 MiB, invalid JSON or a body missing `answered` returns `UNREADABLE_RESPONSE`.
  - Every call sends `X-Request-Id` in the forms of security-design section 4 and the key in `X-API-Key`.
  - `ServiceClientTest` against a fake service built from the JDK's `HttpServer`: success for all five operations; a `3xx` is an error and the second host is never called; a stall before the headers; a stall in the middle of the body (the call ends at its limit, not later); an oversized body; a truncated body; unknown fields ignored; a Problem Details answer gives its `code`; request ID header form and `[A-Za-z0-9._-]{1,64}`; the key appears in the header and nowhere in an error text or in `toString`; a malformed base address is rejected.

- [x] **Step 7: The library session** (BR21.2 to BR21.6; NFR7.21, NFR12.19, NFR12.23)
  - `library` package: `UploadedDocument` and `ReusedDocument` (separate types), `LibrarySession` (preflight list, upload or reuse each sample, poll until all ready within `READY_TIMEOUT`, hold the entries, expose the scope as the set of ids, delete only `UploadedDocument` entries, treat a `404` on delete as gone, list ids that could not be deleted).
  - `LibrarySessionTest` with a stateful fake service: all samples uploaded; one reused after a `409` with `existingDocumentId`; a sample that ends `failed` stops the run with the failure reason; ready timeout; a `401` at the preflight; a lost upload response stops the run; cleanup deletes uploaded ids only and never a reused one or an unrelated document the fake also holds; cleanup after a stop; a delete that fails is listed and the others still go; the preflight list result is not used for anything else.

- [x] **Step 8: Running, report, exit status** (BR20.4, BR21.1, BR22.1, BR22.4, BR23.1, BR24.5, BR24.6; NFR1.15, NFR1.16, NFR8.22, NFR8.23, NFR11.2, NFR12.22)
  - `run` package: `RunSettings` (environment, validation, seconds, minimums), `RunTag` (eight random hexadecimal characters), `QuestionRunner` (warm-up first; then the 25 cases in order, one at a time, each timed with an injected monotonic clock only around the call; scoring and parsing happen after the clock stops; a failed warm-up ends the run as could-not-run), `ExitStatus`, `TopLevelGuard` (prints the one could-not-run line or the one safe crash line, runs cleanup on every ending, returns `0`, `1` or `2`), `EvaluationMain` (a one-line `main`).
  - `report` package: `ReportPrinter` writes to a given stream from enumerations, numbers, ids and error codes only, in the layout of the functional spec.
  - Tests: `RunSettingsTest`; `QuestionRunnerTest` (order and one-at-a-time; scope is the sample ids; the warm-up is excluded from the 25 timings; an error on one case does not stop the run; timings recorded at elapsed time for errors and timeouts; a scorer made slow does not change a measured time; one real-delay check with a generous tolerance); `ReportPrinterTest` (the layout, and a sentinel test: the key and marker strings placed in answer text, excerpts, `detail` and `title` never appear); `TopLevelGuardTest` (a failure injected at each step still cleans up, prints class and step only, exits `2`); `EvaluationRunTest` (end to end against the fake service: a passing set exits `0`, a set with one wrong citation exits `1` with NFR3 named, a slow set exits `1` with NFR1 named, a declined set below 18 exits `1` with NFR4 named, every could-not-run cause exits `2` and prints no verdict).

- [x] **Step 9: Build-shape tests** (BR25.1, BR25.2; NFR2.7, NFR7.20)
  - `BuildSeparationTest`: the root `pom.xml` has no `<modules>`; the `Dockerfile` copies only `.mvn`, `mvnw`, `pom.xml` and `src`; `.dockerignore` lists `evaluation/`; the module's imports and dependencies contain no HTTP, AI or cloud client other than the JDK client in `client`; no class outside `client` uses connection types; no module class imports a service class.
  - `NoCommittedSecretTest`: scans the module's files and `scripts/evaluate.*` for a non-placeholder value after `API_KEY=` or a key-shaped literal.

- [x] **Step 10: Scripts and small configuration changes** (AC5.3.3; BR21.1; NFR7.20, NFR11.2)
  - `scripts/evaluate.ps1` and `scripts/evaluate.sh`, in the style of the smoke scripts: read `API_KEY` from the environment or the uncommitted `.env` (never printed), build the jar with `mvnw -f evaluation/pom.xml -q -DskipTests package` (the module's tests run in its `verify`), start it with the key in the process environment and `BASE_URL`, `READY_TIMEOUT` and `QUESTION_TIMEOUT` passed through, and exit with the program's status.
  - `scripts/verify-unit.ps1`: add one mandatory step, `.\mvnw.cmd -f evaluation/pom.xml verify`, before the Docker steps, so the module's coverage floor, format check and tests have a gate at the unit checkpoint. The existing steps and their order are unchanged.
  - `.dockerignore`: add `evaluation/`. `.env.example`: add three commented lines for `BASE_URL`, `READY_TIMEOUT` and `QUESTION_TIMEOUT` with their defaults and a one-line explanation each. `.gitignore` is not changed (its `target/` pattern already covers `evaluation/target/`).
  - `ScriptsTest` (in the module, text checks only): the scripts pass the key by environment and not as an argument, never echo it, and call the module's `package`, not `verify`.

- [x] **Step 11: Documentation** (ADR-005; deviations above)
  - `docs/adr/0008-evaluation-module.md`: a separate Maven project outside the root build, why not a root module or profile, the pinned PDFBox version, the PDF determinism approach, the scorer's test-first treatment, the request-ID forms, and a line that the u6 release script must run the module's `verify`. Alternatives rejected as in `tech-stack-decisions.md`.

- [x] **Step 12: Full verification and the live run.** In order, stopping at the first failure:
  1. `.\mvnw.cmd -f evaluation/pom.xml verify` (format, all module tests, the 80% floor).
  2. `.\mvnw.cmd verify` at the root (Docker Desktop running): it must be green with the unchanged service tests, and it must not have built or run `evaluation/` (the test count stays at the u4 figure of 505).
  3. The recorded verification command, `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-unit.ps1` (Docker Desktop and LM Studio running with the chat and embedding models loaded), now including the module step.
  4. One live run of `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/evaluate.ps1` against the running stack. Its report is recorded verbatim in `code-summary.md`. An exit of `0` or `1` shows the command works; `1` is a finding about the answers or speed (for example NFR1 on this laptop), reported as it is and never fixed by loosening a threshold. An exit of `2` is a defect in this Unit and is fixed. The library is left as found (the run deletes only what it uploaded).
  5. Write `code-summary.md`, `source-manifest.json` and `traceability.json`.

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
