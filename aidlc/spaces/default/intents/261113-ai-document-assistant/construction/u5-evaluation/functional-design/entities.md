# Entities: u5-evaluation

Inputs:

- `inception/units-generation/unit-of-work.md` (U5) and `inception/units-generation/unit-of-work-story-map.md` (US5.3)
- `inception/user-stories/stories.md` (US5.3)
- `inception/requirements-analysis/requirements.md` (FR9.1, FR9.2, NFR1, NFR3, NFR4)
- `inception/domain-design/components.md` (EvaluationRunner, EvaluationCase) and `decisions.md` (ADR-005)
- `inception/contract-design/contract-summary.md` (C1 REST contract, C2 error codes)
- this stage's `functional-design-questions.md` (Q1 to Q4)

This Unit adds no database table and no migration, and changes nothing in the service. Its entities live in the evaluation module: the committed ones (`SampleDocument`, `EvaluationCase`) are data files, and the rest (`RunSettings`, `CaseResult`, `LatencySummary`, `EvaluationReport`) exist in memory for one run and end as printed output.

```yaml
entities:
  - name: SampleDocument
    owner: EvaluationRunner
    description: One small public PDF that belongs to the evaluation set. Authored by the project from text the project wrote (Q1, option A), so its page numbers are exact and it carries no licence question.
    attributes:
      - { name: fileName,  type: text,    required: true, unique: true, constraints: "ends in .pdf; the name the runner uploads it under and the name cases refer to" }
      - { name: pageCount, type: integer, required: true, min: 4, max: 12 }
      - { name: topic,     type: text,    required: true, constraints: "an everyday subject; a different subject for each sample, so retrieval has to tell them apart" }
    constraints:
      - "the set has 3 to 5 sample documents"
      - "every sample is text-based and contains no confidential content (team Testing Posture: public samples only)"
      - "every sample has different content, so the service's duplicate rule never treats two samples as one document"

  - name: EvaluationCase
    owner: EvaluationRunner
    description: One question of the committed evaluation set, with what a correct run does with it. This is the EvaluationCase of the component catalogue.
    attributes:
      - { name: id,               type: text,    required: true, unique: true, constraints: "stable; E01 to E20 for answerable cases, U01 to U05 for unanswerable ones" }
      - { name: question,         type: text,    required: true, constraints: "not blank, at most 2000 characters (the service limit, FR4.1)" }
      - { name: answerable,       type: boolean, required: true }
      - { name: expectedFileName, type: reference, references: SampleDocument.fileName, required: "when answerable is true; absent otherwise" }
      - { name: expectedPage,     type: integer, min: 1, required: "when answerable is true; absent otherwise", constraints: "at most the sample's pageCount; the physical page, 1-based, as the service reports citations" }
      - { name: factPhrase,       type: text,    required: true, constraints: "an authored phrase that decides the case offline: for an answerable case it appears on the expected page and on no other page of any sample; for an unanswerable case it appears on no page of any sample" }
    constraints:
      - "the set has exactly 20 answerable cases and 5 unanswerable cases"
      - "an unanswerable case names no expected document or page"
      - "the case file is data only; the runner never builds a question from document text at run time"

  - name: WarmUpQuestion
    owner: EvaluationRunner
    description: One extra question asked first and left out of every number, so one slow model load does not decide the speed result (Q3, option A).
    attributes:
      - { name: question, type: text, required: true, constraints: "not blank, at most 2000 characters; about a sample document; not one of the 25 cases" }
    constraints:
      - "exactly one warm-up question exists"
      - "its result is shown in the report as an excluded line and never counted"

  - name: RunSettings
    owner: EvaluationRunner
    description: Where to run and how long to wait, read from the environment at the start of a run (ADR-005).
    attributes:
      - { name: baseUrl,         type: text,     required: true, defaults: "http://127.0.0.1:8080", constraints: "the service address; same name and default as the smoke scripts" }
      - { name: apiKey,          type: text,     required: true, constraints: "no default; never printed, never written to any file, never part of the report" }
      - { name: readyTimeout,    type: duration, required: true, defaults: "600 seconds", min: "30 seconds", constraints: "the longest the run waits for all samples to be ready" }
      - { name: questionTimeout, type: duration, required: true, defaults: "90 seconds", min: "20 seconds", constraints: "the longest the run waits for one answer; above the service's own chat timeout, so the service answers 503 before the client gives up" }
    constraints:
      - "a missing key, an unreadable duration or a value below its minimum stops the run before any call (could not run)"

  - name: LibraryEntry
    owner: EvaluationRunner
    description: What the run knows about one sample after uploading it. It decides which documents the run may delete.
    attributes:
      - { name: sampleFileName, type: reference, references: SampleDocument.fileName, required: true }
      - { name: documentId,     type: uuid, required: true, constraints: "the id the service gave the upload, or the existingDocumentId of a 409 answer" }
      - { name: origin,         type: enumeration, required: true, allowed: [uploaded, reused], constraints: "uploaded when the service answered 202; reused when it answered 409 DUPLICATE_DOCUMENT" }
    constraints:
      - "only an entry with origin uploaded may be deleted by the run (Q4, option A)"
      - "the set of documentId values of all entries is the scope of every question"

  - name: CaseResult
    owner: EvaluationRunner
    description: What happened to one case.
    attributes:
      - { name: caseId,       type: reference, references: EvaluationCase.id, required: true }
      - { name: outcome,      type: enumeration, required: true, allowed: [MATCHED, WRONG_CITATION, DECLINED, ANSWERED_UNANSWERABLE, ERROR] }
      - { name: seconds,      type: decimal, required: true, min: 0, constraints: "the elapsed time of the one call, including a call that ended in an error or a client timeout" }
      - { name: citedPages,   type: list, required: false, constraints: "pairs of sample file name and page taken from the answer's citations; empty unless the answer carried citations" }
      - { name: errorCode,    type: text, required: false, constraints: "the stable Problem Details code, or CLIENT_TIMEOUT or UNREADABLE_RESPONSE; never message text" }
      - { name: requestId,    type: text, required: false, constraints: "the X-Request-Id of the response, when there was one, so a failing call can be found in the service log" }
    constraints:
      - "an answerable case ends in MATCHED, WRONG_CITATION, DECLINED or ERROR; an unanswerable case ends in DECLINED, ANSWERED_UNANSWERABLE or ERROR"
      - "the result holds no answer text, no excerpt text and no question text"

  - name: LatencySummary
    owner: EvaluationRunner
    description: The speed figures of one run, over the 25 timed questions.
    attributes:
      - { name: count,  type: integer, required: true, constraints: "25 on a complete run" }
      - { name: p95,    type: decimal, required: true, constraints: "nearest-rank 95th percentile in seconds" }
      - { name: median, type: decimal, required: true, constraints: "nearest-rank 50th percentile in seconds" }
      - { name: max,    type: decimal, required: true }
      - { name: warmUp, type: decimal, required: true, constraints: "the excluded warm-up call, shown for information" }

  - name: EvaluationReport
    owner: EvaluationRunner
    description: The printed result of a run that could ask all its questions. A run that cannot start or cannot get its samples ready prints a cause and no report.
    attributes:
      - { name: results,     type: list, required: true, constraints: "25 CaseResult rows in case-file order" }
      - { name: latency,     type: reference, references: LatencySummary, required: true }
      - { name: checks,      type: list, required: true, constraints: "three rows, one per NFR1, NFR3 and NFR4: the measured value, the threshold and pass or fail" }
      - { name: verdict,     type: enumeration, required: true, allowed: [PASS, FAIL] }
      - { name: cleanup,     type: text, required: true, constraints: "how many uploaded documents were deleted, how many reused ones were left, and the ids of any that could not be deleted" }
    constraints:
      - "the verdict is PASS only when all three checks pass"
      - "the report never contains the API key, answer text, excerpts or question text"

relationships:
  - { from: EvaluationCase,  to: SampleDocument, cardinality: "many to zero-or-one", direction: "an answerable case names the sample that holds its answer" }
  - { from: LibraryEntry,    to: SampleDocument, cardinality: "one to one", direction: "one entry per sample for the length of a run" }
  - { from: CaseResult,      to: EvaluationCase, cardinality: "one to one", direction: "one result per case" }
  - { from: EvaluationReport, to: CaseResult,    cardinality: "one to many (25)", direction: "holds every result" }
  - { from: EvaluationReport, to: LatencySummary, cardinality: "one to one", direction: "holds the speed figures" }
```

## Summary

Two committed data sets (3 to 5 sample PDFs and a case file of 25 cases plus one warm-up question) and five run-time entities. A run reads its settings, puts each sample into the library (or finds it already there), asks 26 questions one at a time against only those samples, scores each answer by one fixed rule, works out p95 over 25 timings, prints a report with a pass or fail against NFR1, NFR3 and NFR4, and deletes what it uploaded.
