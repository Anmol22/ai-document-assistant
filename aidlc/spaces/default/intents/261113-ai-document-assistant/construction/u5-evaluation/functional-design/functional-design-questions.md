# Functional Design Questions: u5-evaluation

Unit: u5-evaluation (the EvaluationRunner, a separate on-demand client of the service's REST API; ADR-005). Story: US5.3. Requirements: FR9.1, FR9.2, NFR1, NFR3, NFR4.

Already settled upstream, so not asked again: the runner is a client of the running service over REST and reads the service URL and API key from the environment (ADR-005); it is never part of `mvnw verify` or the service image (AC5.3.3); the set has about 20 answerable and about 5 unanswerable questions (FR9.1); the pass checks are NFR1 (p95 at most 15 s), NFR3 (every answered question cites its expected document and page, and every unanswerable question is declined) and NFR4 (at least 18 of about 20 answerable questions answered). Public sample PDFs only (team Testing Posture).

Four decisions need your judgement. Everything else the design settles with a stated default under `## Assumptions` in the functional spec, which you can correct at the approval gate.

## Q1. [Product owner] Where should the sample PDFs come from?

Why it matters: the evaluation is only as meaningful as the documents behind it, and each question needs a known document and page. Only public material may be committed.

- A. Write small sample PDFs ourselves (generated at build time from text we author, 3 to 5 documents of 4 to 12 pages each, on different everyday topics). Page numbers are exact by construction, there are no licensing questions, and the files are tiny. Retrieval is easier than on real documents. (Recommended)
- B. Use real public-domain documents (for example government reports or classic texts, committed as PDFs). More realistic and harder for retrieval, but each page number must be checked by hand, the files are larger, and each document's licence must be checked.
- C. Both: a small authored set plus two or three real public-domain documents. Most realistic, most work.
- X. Other (please specify)

[Answer]: A

## Q2. [Quality] What counts as a correct citation?

Why it matters: an answer can cite more than one place. NFR3 says every answered question must cite its expected document and page, and the evaluation must report zero wrong citations.

- A. Pass when at least one citation is the expected document and page. Extra citations anywhere are allowed. Lenient: a stray wrong citation would not be noticed.
- B. Pass when at least one citation is the expected document and page, and no citation points to a different document. A citation to another page of the expected document is allowed. (Recommended)
- C. Pass only when every citation is the expected document and page. Strictest: a correct answer that also cites a neighbouring page fails.
- X. Other (please specify)

[Answer]: B

## Q3. [Quality] How should latency be measured?

Why it matters: the first question after LM Studio loads a model can take much longer than the rest, and the set has only about 25 questions, so the 95th percentile is close to the slowest single call.

- A. Ask one extra warm-up question first and leave it out of the numbers, then time each of the questions once, in order, one at a time. Report p95 by the nearest-rank method, and also the median and the slowest. A full run takes a few minutes. (Recommended)
- B. Repeat the whole set three times (after the warm-up) and report p95 over about 75 calls. A steadier figure, but a full run takes about three times as long.
- C. Time every call including the first, with no warm-up. Honest about a cold start, but one slow load can fail NFR1.
- X. Other (please specify)

[Answer]: A

## Q4. [Operations] How should the run treat the library it is pointed at?

Why it matters: the service holds your real documents. If the evaluation questions search the whole library, their answers depend on what else is in it, and uploading or deleting could touch documents that are not the evaluation's.

- A. The run uploads its own sample PDFs (reusing one that is already there with the same content), asks every question limited to those documents, and at the end deletes only the documents it uploaded itself. Your other documents are never searched or changed. (Recommended)
- B. Same as A, but it leaves its sample documents in the library afterwards, so a repeat run is faster.
- C. The run asks every question across the whole library with no limit, as a real user would. Most realistic, but results depend on whatever else is stored.
- X. Other (please specify)

[Answer]: A
