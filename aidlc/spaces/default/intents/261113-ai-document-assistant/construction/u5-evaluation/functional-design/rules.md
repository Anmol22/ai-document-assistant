# Business Rules: u5-evaluation

Inputs: `inception/units-generation/unit-of-work.md` (U5), `inception/units-generation/unit-of-work-story-map.md`, `inception/user-stories/stories.md` (US5.3), `inception/requirements-analysis/requirements.md` (FR9.1, FR9.2, NFR1, NFR3, NFR4), `inception/domain-design/components.md` (EvaluationRunner), `inception/domain-design/decisions.md` (ADR-005), `inception/contract-design/contract-summary.md` (C1, C2), and this stage's `functional-design-questions.md` (Q1 to Q4).

Rule groups continue after u4's BR19, so every ID is unique across the service and the evaluation module.

```yaml
rules:
  # --- The evaluation set (BR20) ---
  - id: BR20.1
    statement: The evaluation set holds exactly 20 answerable and 5 unanswerable cases, each well formed.
    category: validation
    applies_to: the case file
    trigger: start of a run, before any call to the service
    logic: "IF the case file does not hold exactly 20 cases with answerable=true and 5 with answerable=false, OR two cases share an id, OR a question is blank or longer than 2000 characters, OR an answerable case lacks an expected sample or page, OR an expected sample is not in the sample set, OR an expected page is below 1 or above that sample's page count, OR an unanswerable case names an expected sample or page THEN the run cannot start"
    violation: could not run (BR24.6); the cause names the case id and the broken condition, never the question text
    source: FR9.1, AC5.3.1
  - id: BR20.2
    statement: The sample documents are small public PDFs written by the project.
    category: constraint
    applies_to: the sample set
    trigger: authoring or changing a sample
    logic: "The set has 3 to 5 sample documents of 4 to 12 pages each. Each is text-based, on a different everyday subject, and generated from text the project wrote, so no third-party content and no confidential content is committed. No two samples have the same content, so the service's duplicate rule never merges them"
    violation: n/a (an authoring rule, checked by BR20.3 and by review)
    source: FR9.1, functional-design Q1, team Testing Posture
  - id: BR20.3
    statement: Every case's expected page is proved by the sample's own text, before the service is called.
    category: validation
    applies_to: the case file and the sample PDFs
    trigger: start of a run
    logic: "For each answerable case, read the text of every page of every sample. IF the case's factPhrase is not found on its expected page of its expected sample, OR is found on any other page of any sample THEN the data set is wrong. For each unanswerable case, IF its factPhrase is found on any page of any sample THEN the data set is wrong"
    violation: could not run (BR24.6); the cause names the case id and the sample, never the text
    source: FR9.1, NFR3
  - id: BR20.4
    statement: One warm-up question is asked first and never counted.
    category: policy
    applies_to: the warm-up question
    trigger: after the samples are ready, before the first case
    logic: "Ask the warm-up question once, scoped as in BR21.5, and record only its elapsed time. Its answer is not scored and its time is not part of any LatencySummary figure. IF the warm-up call ends in an error THEN the service or LM Studio is not usable and the run cannot continue"
    violation: could not run (BR24.6), naming the error code
    source: functional-design Q3, NFR1

  # --- Settings and the library (BR21) ---
  - id: BR21.1
    statement: The service address and key come from the environment, and the key is never shown.
    category: constraint
    applies_to: RunSettings
    trigger: start of a run
    logic: "Read baseUrl (default http://127.0.0.1:8080), apiKey (required), readyTimeout and questionTimeout from the environment. IF the key is absent or blank, OR a duration is not a number of seconds or is below its minimum THEN the run cannot start. Send the key only in the X-API-Key header. Print it nowhere, write it to no file and put it in no report"
    violation: could not run (BR24.6); the cause names the setting, not its value
    source: ADR-005, FR9.2
  - id: BR21.2
    statement: Before touching the library, the run confirms the service is reachable and accepts the key.
    category: validation
    applies_to: the service
    trigger: after BR20.1 and BR20.3 pass
    logic: "Ask for the document list once. IF the service cannot be reached, OR answers 401 THEN stop. The returned list is not otherwise used, and no document in it is read, changed or deleted"
    violation: could not run (BR24.6)
    source: ADR-005, functional-design Q4
  - id: BR21.3
    statement: Each sample is uploaded once, and one the library already holds is reused.
    category: policy
    applies_to: LibraryEntry
    trigger: after BR21.2
    logic: "Upload each sample. IF the service answers 202 THEN record the returned id with origin uploaded. IF it answers 409 DUPLICATE_DOCUMENT THEN record the existingDocumentId with origin reused. IF it answers anything else THEN stop"
    violation: could not run (BR24.6), naming the sample file and the error code
    source: components.md (a duplicate counts as already present), functional-design Q4
  - id: BR21.4
    statement: The run waits until every sample is ready, and stops if one cannot be.
    category: constraint
    applies_to: LibraryEntry
    trigger: after BR21.3
    logic: "Poll each sample's status at a short interval until all are ready. IF any status is failed THEN stop. IF all are not ready within readyTimeout THEN stop"
    violation: could not run (BR24.6), naming the sample and the failureReason, or the timeout; cleanup (BR21.6) still runs
    source: FR9.2
  - id: BR21.5
    statement: Every question is limited to the samples, so the rest of the library cannot change the result.
    category: constraint
    applies_to: the warm-up and every case
    trigger: each question
    logic: "Send documentIds equal to the ids of all LibraryEntry rows, and no others. The run never asks without a scope"
    violation: n/a
    source: functional-design Q4, FR4.2
  - id: BR21.6
    statement: The run deletes only the documents it uploaded itself, and always tries.
    category: policy
    applies_to: LibraryEntry
    trigger: the end of the run, whatever its outcome, including a stop under BR21.4 or BR24.6
    logic: "For each entry with origin uploaded, delete it. A 404 counts as already gone. A reused entry and every other document in the library are never deleted. IF a delete fails THEN carry on with the rest and list the ids that remain. A failed delete does not change the verdict"
    violation: n/a (a warning line in the report)
    source: functional-design Q4

  # --- Asking and scoring (BR22) ---
  - id: BR22.1
    statement: Questions are asked one at a time, in case-file order.
    category: policy
    applies_to: the run
    trigger: after BR20.4
    logic: "Send the 25 cases one after another; the next is sent only after the previous call has ended. An error on one case does not stop the run"
    violation: n/a
    source: functional-design Q3, FR9.2
  - id: BR22.2
    statement: An answerable case passes its citation check only when it cites the expected document and page and cites no other document.
    category: calculation
    applies_to: answerable cases
    trigger: each answerable case's response
    logic: "IF the call fails or times out THEN ERROR. ELSE IF the answer has answered=false THEN DECLINED. ELSE (answered=true): IF at least one citation has documentId equal to the expected sample's id AND page equal to the expected page, AND no citation has a documentId different from the expected sample's id THEN MATCHED. OTHERWISE WRONG_CITATION, including an answer with no citation at all. A citation to another page of the expected document is allowed"
    violation: n/a (the outcome is the result)
    source: AC5.3.1, NFR3, functional-design Q2
  - id: BR22.3
    statement: An unanswerable case passes only when the service declines it.
    category: calculation
    applies_to: unanswerable cases
    trigger: each unanswerable case's response
    logic: "IF the call fails or times out THEN ERROR. ELSE IF answered=false THEN DECLINED. ELSE ANSWERED_UNANSWERABLE"
    violation: n/a (the outcome is the result)
    source: AC5.3.1, NFR3
  - id: BR22.4
    statement: Responses are read as the public contract defines them, and failures are recorded by their stable code.
    category: constraint
    applies_to: every response
    trigger: each question
    logic: "Read answered and citations (documentId, page) and ignore every other field. Record the Problem Details code of a failed call, or CLIENT_TIMEOUT when questionTimeout passes, or UNREADABLE_RESPONSE when a 200 body cannot be read, together with the X-Request-Id. Never assert on message text. Record no answer text, excerpt text or question text"
    violation: n/a
    source: contract C1 and C2 ownership rules, AC5.3.1

  # --- Latency (BR23) ---
  - id: BR23.1
    statement: Each of the 25 questions is timed once, from sending to the last byte of the response.
    category: calculation
    applies_to: every case
    trigger: each question
    logic: "Read a monotonic clock just before the request is sent and again when the whole response has been read. The difference is the case's seconds. A call that ended in an error or a client timeout keeps its elapsed time. Upload, polling and cleanup time is not counted. The warm-up is not one of the 25"
    violation: n/a
    source: AC5.3.2, NFR1, functional-design Q3
  - id: BR23.2
    statement: p95 is the nearest-rank value, shown with the median and the slowest.
    category: calculation
    applies_to: LatencySummary
    trigger: after the last case
    logic: "Sort the 25 times ascending. The value at rank ceil(0.95 x 25), the 24th, is p95; the value at rank ceil(0.5 x 25), the 13th, is the median; the 25th is the maximum. The comparison with the limit uses the unrounded value; the report shows two decimals"
    violation: n/a
    source: AC5.3.2, NFR1, functional-design Q3

  # --- Verdict and report (BR24) ---
  - id: BR24.1
    statement: NFR1 passes when p95 is at most 15 seconds.
    category: calculation
    applies_to: EvaluationReport
    trigger: after BR23.2
    logic: "IF p95 <= 15.0 seconds THEN NFR1 passes ELSE it fails"
    violation: FAIL for NFR1
    source: AC5.3.2, NFR1
  - id: BR24.2
    statement: NFR3 passes when no answer cites wrongly and every unanswerable question is declined.
    category: calculation
    applies_to: EvaluationReport
    trigger: after the last case
    logic: "IF the number of WRONG_CITATION results is 0 AND the number of unanswerable cases with outcome DECLINED is 5 THEN NFR3 passes ELSE it fails. An answerable case that is DECLINED or ERROR is not an answer and does not breach NFR3; NFR4 covers it. An unanswerable case that is ERROR is not a decline"
    violation: FAIL for NFR3
    source: AC5.3.2, NFR3
  - id: BR24.3
    statement: NFR4 passes when at least 18 of the 20 answerable questions are answered.
    category: calculation
    applies_to: EvaluationReport
    trigger: after the last case
    logic: "Count answerable cases with outcome MATCHED or WRONG_CITATION. IF the count >= 18 THEN NFR4 passes ELSE it fails"
    violation: FAIL for NFR4
    source: AC5.3.2, NFR4
  - id: BR24.4
    statement: The overall verdict is PASS only when all three checks pass.
    category: calculation
    applies_to: EvaluationReport
    trigger: after BR24.1 to BR24.3
    logic: "IF NFR1, NFR3 and NFR4 all pass THEN PASS ELSE FAIL, naming each check that failed"
    violation: FAIL
    source: AC5.3.2
  - id: BR24.5
    statement: The report shows every case, the speed figures, the three checks and what happened to the library, and nothing sensitive.
    category: policy
    applies_to: EvaluationReport
    trigger: after BR24.4 and BR21.6
    logic: "Print one line per case: id, answerable or not, outcome, expected file and page (answerable only), cited file and page pairs, seconds, and the error code and request ID for an ERROR. Then the warm-up time marked excluded, p95, median and max, the three checks with measured value against threshold, the verdict, and the cleanup note. Never print the API key, an answer, an excerpt or a question"
    violation: n/a
    source: AC5.3.1, AC5.3.2, FR9.2, project rule (no question or document text in logs)
  - id: BR24.6
    statement: A run that cannot ask all its questions ends with a cause, not a verdict, and a distinct exit status.
    category: policy
    applies_to: the run
    trigger: any stop under BR20.1, BR20.3, BR20.4, BR21.1 to BR21.4
    logic: "Print one line naming the cause, still run BR21.6 where anything was uploaded, and exit with status 2. A complete run exits 0 on PASS and 1 on FAIL"
    violation: n/a
    source: FR9.2

  # --- Separation (BR25) ---
  - id: BR25.1
    statement: The evaluation never runs as part of the build or the service.
    category: constraint
    applies_to: the evaluation module
    trigger: building or running the service
    logic: "The module runs only when its own command is started on purpose. The default verification command does not start it, no module file is part of the service image, and the module's own build does not need the service, LM Studio or Docker"
    violation: n/a (checked by a build test)
    source: AC5.3.3, ADR-005
  - id: BR25.2
    statement: The runner is an ordinary client of the public REST API.
    category: constraint
    applies_to: the evaluation module
    trigger: any call
    logic: "The module uses only the C1 operations upload, get document, delete document, list documents and ask question, with the key header. It does not reach the database or LM Studio, and it imports no code from the service"
    violation: n/a (checked by a build test)
    source: ADR-005, contract C1
```

## Rules summary

| Group | Rules | Story |
|---|---|---|
| The evaluation set | BR20.1 to BR20.4 | US5.3 |
| Settings and the library | BR21.1 to BR21.6 | US5.3 |
| Asking and scoring | BR22.1 to BR22.4 | US5.3 |
| Latency | BR23.1, BR23.2 | US5.3 |
| Verdict and report | BR24.1 to BR24.6 | US5.3 |
| Separation | BR25.1, BR25.2 | US5.3 |
