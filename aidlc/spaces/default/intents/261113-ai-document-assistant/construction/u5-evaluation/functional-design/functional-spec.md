# Functional Specification: u5-evaluation

## Purpose and stories

This Unit measures whether the running service answers well and fast enough. It adds a separate, on-demand command that puts a few public sample PDFs into the library, asks 25 fixed questions through the public API like any other client, checks every citation and every decline, works out the 95th percentile of the answer time, and prints a pass or fail against NFR1, NFR3 and NFR4. It changes nothing in the service.

Inputs: `unit-of-work.md` (U5), `unit-of-work-story-map.md`, `stories.md`, `requirements.md`, `components.md` (EvaluationRunner), `decisions.md` (ADR-005) and `contract-summary.md` (C1 and C2).

| Story | What it needs | Rules |
|---|---|---|
| US5.3 Measure answer quality and speed | the sample PDFs and case file, a run that uploads, waits, asks and scores, a speed figure, a verdict, and a run that stays out of `mvnw verify` | BR20.1 to BR25.2 |

Acceptance criteria covered: AC5.3.1 (per-question result), AC5.3.2 (p95 and overall verdict), AC5.3.3 (not part of `mvnw verify`).

## Decisions recorded

- **Sample PDFs are written by the project (Q1, option A).** 3 to 5 documents of 4 to 12 pages, generated from authored text. Page numbers are exact by construction, there is no licence to check, and the files are tiny. The cost: retrieval over short, clean authored text is easier than over real documents, so a PASS here shows the pipeline works, not that it copes with every real PDF.
- **A correct citation (Q2, option B).** An answerable case passes when at least one citation is the expected document and page and no citation points to another document. A neighbouring page of the right document is fine. This catches the failure NFR3 exists for, an answer that cites the wrong document, without failing a correct answer that also cites the next page.
- **One warm-up, then one timed pass (Q3, option A).** One extra question first, left out of the numbers; then the 25 cases once each, one at a time. p95 uses the nearest-rank method, so with 25 timings it is the 24th, the second slowest. The median and the slowest are printed beside it. The cost: with 25 timings, p95 moves with the second slowest call, so one bad run can fail NFR1.
- **The library is protected (Q4, option A).** The run uploads its own samples (or reuses identical ones already there), limits every question to those documents, and deletes only what it uploaded. Other documents are never searched, changed or deleted.

## Order of a run

1. Read settings (BR21.1) and check the case file and the samples against each other (BR20.1, BR20.3). Nothing has touched the service yet, so a data mistake stops the run cleanly.
2. Confirm the service answers and accepts the key (BR21.2).
3. Upload the samples, wait until all are ready (BR21.3, BR21.4).
4. Ask the warm-up question (BR20.4), then the 25 cases one at a time (BR22.1).
5. Score each answer (BR22.2 to BR22.4), time each call (BR23.1), then work out the speed figures and the three checks (BR23.2, BR24.1 to BR24.4).
6. Delete what the run uploaded (BR21.6) and print the report (BR24.5). Step 6 also happens when the run stops early (BR24.6).

## WF-S: Set up the run

1. Read `BASE_URL` (default `http://127.0.0.1:8080`), `API_KEY`, `READY_TIMEOUT` and `QUESTION_TIMEOUT` from the environment (BR21.1). A missing key or bad duration stops the run.
2. Load the case file and the sample list. Check the shape of the set (BR20.1).
3. Read the text of every page of every sample and prove each case's fact phrase against its expected page (BR20.3).
4. Ask the service for the document list once. A refused connection or a `401` stops the run (BR21.2).
5. For each sample in turn: upload it. `202` records the id as `uploaded`. `409 DUPLICATE_DOCUMENT` records `existingDocumentId` as `reused`. Anything else stops the run (BR21.3).
6. Poll each sample's status until all are `ready`. A `failed` sample, or the ready timeout, stops the run (BR21.4).

## WF-Q: Ask and score one case

1. Send `POST /api/v1/questions` with the case's question and `documentIds` equal to every sample's id (BR21.5). Start the clock just before sending (BR23.1).
2. Read the whole response, stop the clock, and keep the elapsed time. If `QUESTION_TIMEOUT` passes first, the call is `ERROR` with code `CLIENT_TIMEOUT` and its elapsed time is the timeout.
3. A non-200 answer is `ERROR` with its Problem Details `code` and `X-Request-Id`. A 200 whose body cannot be read is `ERROR` with `UNREADABLE_RESPONSE` (BR22.4).
4. Otherwise score it:

   | Case kind | Answer | Citations | Outcome |
   |---|---|---|---|
   | answerable | `answered=false` | none | `DECLINED` |
   | answerable | `answered=true` | at least one is expected document and page, none is another document | `MATCHED` |
   | answerable | `answered=true` | none matches, or one is another document, or there are none | `WRONG_CITATION` |
   | unanswerable | `answered=false` | none | `DECLINED` (a pass) |
   | unanswerable | `answered=true` | any | `ANSWERED_UNANSWERABLE` |

5. Record the result (BR22.2, BR22.3). Whatever happened, go on to the next case (BR22.1).

## WF-V: Work out the verdict

1. Sort the 25 timings. p95 is the 24th, the median the 13th, the maximum the 25th (BR23.2).
2. NFR1: p95 at most 15.0 seconds (BR24.1).
3. NFR3: no `WRONG_CITATION` result, and all 5 unanswerable cases `DECLINED` (BR24.2).
4. NFR4: at least 18 answerable cases `MATCHED` or `WRONG_CITATION`, that is answered (BR24.3).
5. The verdict is `PASS` only when all three pass (BR24.4).

The three checks use different counts on purpose. A wrong citation counts as answered for NFR4 but fails NFR3, so a model that answers everything and cites badly cannot pass by being busy.

## WF-C: Clean up and report

1. Delete every `uploaded` sample. A `404` counts as gone. A `reused` sample, and every other document, stays (BR21.6). A failed delete is listed in the report and does not change the verdict.
2. Print one line per case, the speed figures, the three checks, the verdict and the cleanup note (BR24.5).
3. Exit with `0` for PASS, `1` for FAIL (BR24.6).

A run that stops before the questions are asked prints one line naming the cause, still cleans up, and exits with `2`. It prints no verdict, so a setup problem never reads as a quality failure.

## State: one run

```mermaid
stateDiagram-v2
    [*] --> Configured: settings read and set checked
    Configured --> LibraryReady: samples uploaded or reused, all ready
    LibraryReady --> WarmedUp: warm-up asked
    WarmedUp --> Asking: first case sent
    Asking --> Asking: next case
    Asking --> Scored: last case answered or failed
    Scored --> CleanedUp: uploaded samples deleted
    CleanedUp --> [*]: report printed, exit 0 or 1
    Configured --> CouldNotRun: BR20.1, BR20.3, BR21.1, BR21.2, BR21.3 or BR21.4 stop
    LibraryReady --> CouldNotRun: BR20.4 stops
    CouldNotRun --> CleanedUp: cleanup, then exit 2
```
<!-- Text fallback: a run goes from configured, to library ready, to warmed up, then asks each case in turn. After the last case it is scored, cleaned up and reported with exit 0 or 1. A stop in setup or at the warm-up goes to could-not-run, then cleanup, then exit 2. -->

## Report layout

```text
case  kind        outcome          expected          cited               seconds
E01   answerable  MATCHED          budget.pdf p3     budget.pdf p3         8.42
E02   answerable  DECLINED         budget.pdf p5     -                     2.10
U01   unanswerable DECLINED        -                 -                     1.95
E07   answerable  ERROR            garden.pdf p2     -                    90.00  CLIENT_TIMEOUT  request-id 8f3a...

warm-up (excluded): 31.20 s
latency  p95 11.84 s   median 7.90 s   max 14.20 s   (25 timed)
NFR1  p95 <= 15 s            11.84 s    PASS
NFR3  0 wrong, 5/5 declined  0 wrong, 5/5   PASS
NFR4  >= 18 answered of 20   19         PASS
verdict: PASS
library: deleted 4 uploaded sample(s); left 0 reused
```

(The file names above are examples. The real sample names are chosen when the samples are written.)

## Configuration

| Setting | Default | Env |
|---|---|---|
| service address | `http://127.0.0.1:8080` | `BASE_URL` |
| API key | none; required | `API_KEY` |
| wait for samples | 600 s (at least 30 s) | `READY_TIMEOUT` |
| wait for one answer | 90 s (at least 20 s) | `QUESTION_TIMEOUT` |

`BASE_URL` and `API_KEY` use the same names as `scripts/smoke.ps1` and `scripts/smoke.sh`, so one `.env` serves all three. The key is not read from a file by the module itself unless a later stage chooses to mirror what the smoke scripts do.

## Error and edge handling

| Situation | Behaviour |
|---|---|
| Service not running, or wrong key | stop with a cause, exit 2 (BR21.2) |
| A sample is already in the library | reused, scoped to, and not deleted (BR21.3, BR21.6) |
| A sample ends `failed` | stop with the sample name and `failureReason`, clean up, exit 2 (BR21.4) |
| LM Studio down at the warm-up (`503 LLM_UNAVAILABLE`) | stop, exit 2 (BR20.4) |
| LM Studio fails on a later case | that case is `ERROR`, the run goes on, and the verdict reflects it (BR22.4) |
| An answer takes longer than the limit | `ERROR CLIENT_TIMEOUT`, counted at its elapsed time in the latency figures |
| Run interrupted by the user | uploaded samples may stay behind; the next run finds them as duplicates, reuses them, and leaves them (see assumptions) |
| A document delete fails at the end | listed in the report; the verdict is unchanged (BR21.6) |
| The service adds a response field | ignored (BR22.4) |

## Assumptions

These are defaults the design chose because no requirement or answer settles them. Say at the approval step if any is wrong.

- **Exactly 20 and 5.** FR9.1 says "about 20" and "about 5", while NFR4 gives a threshold of 18 of "about 20". The set is fixed at exactly 20 answerable and 5 unanswerable cases, so the thresholds are exact: 18 of 20, 5 of 5.
- **All 25 questions are timed.** Declined questions are included in the speed figures as well as answered ones. NFR1 speaks of "answer latency" without separating them, and including all 25 is the more honest measure of what a user waits for.
- **A failed call counts at its elapsed time.** An error or a client timeout stays in the 25 timings rather than being dropped, so failures cannot make the speed look better.
- **The warm-up aborts the run on failure.** If LM Studio cannot answer the warm-up, nothing later is meaningful, so the run stops with a cause (exit 2) rather than recording 25 errors.
- **The warm-up and each case are scoped to the samples.** The warm-up question is about a sample document, so it also loads the retrieval path the cases use.
- **A fact phrase per case.** Each case carries one authored phrase so the samples can be checked offline against the expected pages (BR20.3). This is one attribute more than the component catalogue lists for `EvaluationCase`; the catalogue's fields are all kept.
- **An interrupted run can leave samples behind.** If the owner stops a run half way, the uploaded samples stay in the library. The next run reuses them (the service answers `409`) and, since it did not upload them, leaves them. They are small, are tagged by their sample names, and can be deleted from the library by hand. The alternative, deleting any library document whose name matches a sample, would risk deleting something the owner uploaded.
- **The report prints no question or answer text.** Cases are named by id. The project rule not to log document, chunk or question text is applied to the runner too, even though the samples are public, so the habit and the tests stay simple.
- **No report file.** The report goes to the terminal and the exit status says pass, fail or could-not-run. A saved JSON report is not asked for by any requirement.
- **Evaluation of speed is only meaningful on the reference laptop.** NFR1 is defined for that machine with the models loaded in LM Studio. The runner measures what it sees and does not try to detect the hardware.

## Derived views

### Entity relationships

Derived from `entities.md`.

```mermaid
erDiagram
    SampleDocument ||--o{ EvaluationCase : "holds the answer of"
    SampleDocument ||--|| LibraryEntry : "is placed in the library as"
    EvaluationCase ||--|| CaseResult : "produces"
    EvaluationReport ||--|{ CaseResult : "holds 25"
    EvaluationReport ||--|| LatencySummary : "holds"
    RunSettings ||--|| EvaluationReport : "configures the run of"
```
<!-- Text fallback: a sample document holds the answers of several cases and is placed in the library as one library entry. Each case produces one result. A report holds 25 results and one latency summary, and is the product of one run configured by the run settings. -->

### Rules summary

Derived from `rules.md`.

| Group | Rules | Story |
|---|---|---|
| The evaluation set | BR20.1 to BR20.4 | US5.3 |
| Settings and the library | BR21.1 to BR21.6 | US5.3 |
| Asking and scoring | BR22.1 to BR22.4 | US5.3 |
| Latency | BR23.1, BR23.2 | US5.3 |
| Verdict and report | BR24.1 to BR24.6 | US5.3 |
| Separation | BR25.1, BR25.2 | US5.3 |
