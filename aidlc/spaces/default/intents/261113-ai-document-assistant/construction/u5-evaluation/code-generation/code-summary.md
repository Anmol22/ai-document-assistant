# Code Summary: u5-evaluation

Plan: `code-generation-plan.md` (Steps 1 to 12, all ticked). Testing Contract: custom. The scorer, percentile and verdict logic (`CitationScorer`, `Percentiles`, `VerdictCalculator`) was tested first, shown failing, and implemented second (Steps 2 and 3). Every other layer was implemented first and then tested.

## What was built

| Area | Result |
|---|---|
| Module | `evaluation/` is its own Maven project (root package `dev.docassistant.evaluation`, split by feature: `cases`, `samples`, `client`, `scoring`, `library`, `report`, `run`). Spring Boot 4.1.2 bill of materials for versions only; PDFBox pinned at **3.0.7** (the version the service resolves); Jackson 3 (`tools.jackson`); plugins at the root build's versions plus Maven Shade 3.6.2 for the one runnable jar `evaluation/target/evaluation-runner.jar`. The root `pom.xml` is unchanged and has no `<modules>` |
| Scoring | `CitationScorer` (BR22.2, BR22.3, document ids and pages), `Percentiles` (nearest rank in integer arithmetic, no rounding), `VerdictCalculator` (NFR1 at most 15.0 s unrounded, NFR3, NFR4 at 18, overall verdict, names of failing checks) |
| Data | Four authored sample PDFs (6, 6, 5 and 5 pages) with their authored `.txt` sources, and `cases.json` with 20 answerable cases, 5 unanswerable cases and one warm-up question. `CaseFile` checks BR20.1 (and the warm-up with the same limits); `SampleTextCheck` proves all 25 fact phrases against their pages (BR20.3); `SampleGenerator` writes byte-identical PDFs (fixed font, fixed trailer ID, no dates, no compression) |
| Client | `ServiceClient` is the only class that opens a connection: JDK `HttpClient`, redirects off, HTTP/1.1, five operations. **Each call is one task with one deadline** that covers sending and the whole body read, which stops at 1 MiB; the task is cancelled and the stream closed at the deadline (5 s connect, 30 s for list/upload/status/delete, `QUESTION_TIMEOUT` for a question). `ApiKey` has a masked text form and a package-private reader. `QuestionScope` makes an unscoped question impossible |
| Library | `LibrarySession`: preflight, upload or reuse (`UploadedDocument` and `ReusedDocument` are separate types of the sealed `LibraryEntry`), poll until ready, delete only uploaded entries, a `404` counts as gone, a failed delete is listed |
| Run | `RunSettings` (seconds), `RunTag`, `QuestionRunner` (warm-up, then 25 cases one at a time, monotonic clock around the call only), `TopLevelGuard` (the order of a run, cleanup on every ending, one safe line, exit `0`/`1`/`2`), `EvaluationMain` (one-line `main`) |
| Report | `ReportPrinter` prints from enumerations, numbers, ids, file names and error codes only |
| Scripts and config | `scripts/evaluate.ps1` and `evaluate.sh` (key through the process environment, build with `package -DskipTests`, exit with the program's status); `scripts/verify-unit.ps1` gains the mandatory module step; `.dockerignore` lists `evaluation/`; `.env.example` documents `BASE_URL`, `READY_TIMEOUT`, `QUESTION_TIMEOUT` as commented lines |
| Docs | `docs/adr/0008-evaluation-module.md` (includes the line that the u6 release script must run the module's `verify`) |

The service's `src/`, root `pom.xml` and `Dockerfile` were not touched (no file under `src/` has a modification time from this work).

## Files

75 files under `evaluation/` (the `pom.xml`, 7 `package-info.java` files, 37 main classes and records, 9 resources, 21 test files of which 4 are test helpers; `source-manifest.json` has the exact list), plus `scripts/evaluate.ps1`, `scripts/evaluate.sh`, `scripts/verify-unit.ps1` (modified), `.dockerignore` (modified), `.env.example` (modified) and `docs/adr/0008-evaluation-module.md`.

To regenerate the sample PDFs after changing an authored text (Step 5):

```
java -cp evaluation/target/evaluation-runner.jar dev.docassistant.evaluation.samples.SampleGenerator evaluation/src/main/resources/samples
```

(Build the jar first with `.\mvnw.cmd -f evaluation/pom.xml -q -DskipTests package`. Use JDK 21: `$env:JAVA_HOME\bin\java`; the `java` on this machine's `PATH` is 17.) The data test fails if a committed PDF no longer equals a fresh generation.

## Testing order evidence (NFR9.3)

**Red, before Step 3** (`.\mvnw.cmd -f evaluation/pom.xml -q test "-Dtest=CitationScorerTest,PercentilesTest,VerdictCalculatorTest"`, exit non-zero): `CitationScorerTest` 16 run, 16 errors; `PercentilesTest` 8 run, 2 failures, 6 errors; `VerdictCalculatorTest` 9 run, 9 errors; all `java.lang.UnsupportedOperationException: not implemented` (the two failures were the tests that expect an `IllegalArgumentException` for empty input and for a bad percent). 33 tests, none passing. Only empty signatures existed (`Outcome`, `Citation`, `AnswerView`, `CaseResult`, `Verdict` and stubs that throw).

**Green, Step 3**: the same command, exit 0, silent in `-q` mode.

## Test coverage summary

Module `.\mvnw.cmd -f evaluation/pom.xml verify`: **177 tests, 0 failures, 0 errors** (plain unit tests; no Docker, database or LM Studio). JaCoCo: **95.9% lines** (833 of 869), above the 80% floor, "All coverage checks have been met"; branches 379 of 430. Spotless passed. The only JaCoCo exclusion is `EvaluationMain`.

| Class | Tests |
|---|---|
| `ServiceClientTest` | 21 |
| `EvaluationRunTest` | 18 |
| `CitationScorerTest` (parameterised) | 16 |
| `LibrarySessionTest` | 14 |
| `CaseFileTest` | 13 |
| `TopLevelGuardTest` (parameterised over the 9 steps) | 12 |
| `SampleTextCheckTest` | 10 |
| `SampleGeneratorTest`, `VerdictCalculatorTest` | 9 each |
| `BuildSeparationTest`, `PercentilesTest`, `QuestionRunnerTest`, `RunSettingsTest` | 8 each |
| `ReportPrinterTest`, `SampleDataTest` | 7 each |
| `ScriptsTest` | 6 |
| `NoCommittedSecretTest` | 3 |

Root service build `.\mvnw.cmd verify` (Docker Desktop running): **505 tests (423 unit, 82 integration), 0 failures**, line coverage 94.1% (2011 of 2136), "All coverage checks have been met". The count equals the u4 figure, and `target/` holds no `evaluation` output, so the module was neither built nor run.

## Commands and results

| # | Command | Result |
|---|---|---|
| 1 | `.\mvnw.cmd -f evaluation/pom.xml -q compile` | exit 0 |
| 2 | scoring tests (Red) | 33 tests, none passing (above) |
| 3 | scoring tests (Green) | exit 0 |
| 4 | `.\mvnw.cmd -f evaluation/pom.xml verify` | BUILD SUCCESS, 177 tests, 95.9% lines |
| 5 | `.\mvnw.cmd verify` | BUILD SUCCESS, 505 tests, 94.1% lines, evaluation not built |
| 6 | `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-unit.ps1` | `verify-unit: PASSED` (root verify, module verify, `docker compose up -d --build`, smoke: answer in 11.5 s citing `skeleton-sample.pdf` page 2, listed, deleted) |
| 7 | `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/evaluate.ps1` | **exit 0, verdict PASS** (below) |

## The live evaluation run (verbatim)

Run against the live stack and live LM Studio (chat and embedding models loaded) on the owner's laptop:

```text
evaluate: building the runner
evaluate: running
case  kind          outcome                expected                             cited                                 seconds
E01   answerable    MATCHED                community-garden-handbook.pdf p2     community-garden-handbook.pdf p2         7.64
E02   answerable    MATCHED                community-garden-handbook.pdf p3     community-garden-handbook.pdf p3         8.68
E03   answerable    MATCHED                community-garden-handbook.pdf p4     community-garden-handbook.pdf p4         8.59
E04   answerable    MATCHED                community-garden-handbook.pdf p5     community-garden-handbook.pdf p5         8.44
E05   answerable    MATCHED                community-garden-handbook.pdf p6     community-garden-handbook.pdf p6        10.16
E06   answerable    MATCHED                home-energy-guide.pdf p2             home-energy-guide.pdf p2                 8.26
E07   answerable    DECLINED               home-energy-guide.pdf p3             -                                        8.45
E08   answerable    MATCHED                home-energy-guide.pdf p4             home-energy-guide.pdf p4                 8.03
E09   answerable    MATCHED                home-energy-guide.pdf p5             home-energy-guide.pdf p5                 8.36
E10   answerable    MATCHED                home-energy-guide.pdf p6             home-energy-guide.pdf p6                 8.30
E11   answerable    MATCHED                library-visitor-guide.pdf p1         library-visitor-guide.pdf p1             8.31
E12   answerable    MATCHED                library-visitor-guide.pdf p2         library-visitor-guide.pdf p2             8.11
E13   answerable    MATCHED                library-visitor-guide.pdf p3         library-visitor-guide.pdf p3             9.05
E14   answerable    MATCHED                library-visitor-guide.pdf p4         library-visitor-guide.pdf p4             9.22
E15   answerable    MATCHED                library-visitor-guide.pdf p5         library-visitor-guide.pdf p5             8.46
E16   answerable    MATCHED                trail-safety-notes.pdf p1            trail-safety-notes.pdf p1                8.49
E17   answerable    MATCHED                trail-safety-notes.pdf p2            trail-safety-notes.pdf p2                8.58
E18   answerable    MATCHED                trail-safety-notes.pdf p3            trail-safety-notes.pdf p3               10.17
E19   answerable    MATCHED                trail-safety-notes.pdf p4            trail-safety-notes.pdf p4               11.51
E20   answerable    MATCHED                trail-safety-notes.pdf p5            trail-safety-notes.pdf p5                8.52
U01   unanswerable  DECLINED               -                                    -                                        8.28
U02   unanswerable  DECLINED               -                                    -                                        8.40
U03   unanswerable  DECLINED               -                                    -                                        8.43
U04   unanswerable  DECLINED               -                                    -                                        7.93
U05   unanswerable  DECLINED               -                                    -                                        8.18

warm-up (excluded): 7.31 s
latency  p95 10.17 s   median 8.44 s   max 11.51 s   (25 timed)
NFR1  p95 <= 15 s              10.17 s                    PASS
NFR3  0 wrong, 5/5 declined    0 wrong, 5/5 declined      PASS
NFR4  >= 18 answered of 20     19 of 20                   PASS
verdict: PASS
library: deleted 4 uploaded sample(s); left 0 reused
exit 0
```

Finding: case E07 (the curtains question, `home-energy-guide.pdf` page 3) was declined by the service. NFR4 still passes (19 of 20, the threshold is 18), and no threshold was changed. It is worth a look at the relevance threshold (`ANSWERING_RELEVANCE_THRESHOLD`, 0.55) if E07 keeps declining on later runs. One run of a language model is one sample: p95 here is the second slowest call of 25.

## Content review (Step 5)

All four samples and the 25 questions were written for this project. Places, people and numbers are invented (a garden on "Fennel Lane", the "Northfield Energy Office", "Harbourview Public Library", "Cedar Ridge", the telephone number 555-0199), so no third-party text and no confidential content is committed. The authored text is plain ASCII, enforced by a test. No two samples share a page.

## Deviations from the plan

1. **The Red output is recorded here and in the stage `memory.md`, not in the plan file.** The plan says to record it "in the plan's note for this step", but the instruction for this work allows only tick marks in the plan file, so the tick marks were the only change made to it.
2. **177 module tests, not "about 90".** Parameterised tests (the scorer table, the guard over nine steps) and the sentinel and boundary checks count individually. The Standard strategy floor of five to eight tests per component is exceeded.
3. **`CitationScorer` is not `final`.** A test subclass makes scoring slow to prove that scoring cannot change a measured time (NFR1.16).
4. **Seams added for the tests:** `TopLevelGuard.StepProbe` (inject a failure at a named step), `LibrarySession.Sleeper` and a clock supplier (no real waiting for the ready timeout), `DataSet` (a run over a broken data set). `CouldNotRunException` sits in the root package so that `cases`, `library`, `run` and the guard share it without a package cycle; `DataSetException` serves `cases` and `samples`.
5. **`CaseResult` also holds the expected file name and page**, so the report can print the expected column from the result alone.
6. **`scripts/verify-unit.ps1` steps are renumbered from four to five** (the module `verify` is step 2); the existing steps and their order are unchanged.
7. **The run scripts use `JAVA_HOME`'s `java` when it is set.** The `java` on this machine's `PATH` is 17, and the jar is built for 21.
8. **The ready-timeout message shows whole seconds**, so a sub-second timeout used in a test reads "0 s". Production values are at least 30 s.
9. **Traceability:** the tool's `--write-upstream` listed 36 IDs; 13 more that the Unit carries (NFR1.15, NFR1.16, NFR3.7, NFR3.8, NFR4.1, NFR9.2, NFR9.3, NFR10.2, NFR11.2, NFR12.19, NFR12.21, NFR12.22, NFR12.23) were added by hand with their targets.
10. **Process note:** the first ten scoring source files (`Outcome`, `Citation`, `AnswerView`, `CaseResult`, `LatencySummary`, `CheckResult`, `Verdict` and the three stubs) were created with a shell heredoc instead of the file-write tool. They were rewritten or formatted by later tool edits and are covered by the passing build.
11. **A flaky test was fixed during the work:** the question body was built from `Map.of`, whose order differs between JVM runs; the client now writes the fields in a fixed order.

## Not run, or not proven

- `scripts/evaluate.sh` was checked by text tests only; it was not executed (this machine ran the Windows script). Its executable bit was set with `chmod`; the repository is not under git control yet, so the mode is not recorded anywhere.
- The 30-second production limits are proved with short limits in tests, not with a real 30-second stall.
- A single live run is one sample of a model's behaviour; the evaluation should be repeated before tagging a release.
