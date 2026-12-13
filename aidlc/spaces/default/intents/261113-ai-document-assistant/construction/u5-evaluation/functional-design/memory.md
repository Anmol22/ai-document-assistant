> This file is kept up to date automatically while the stage runs.

## Interpretations
- 2026-11-28T12:40:00Z — Q1 A, Q2 B, Q3 A, Q4 A (owner chose "the recommended options"). Fixed the set at exactly 20 answerable and 5 unanswerable so NFR4's 18 of 20 is exact.
- 2026-11-28T12:40:00Z — Chose to time all 25 questions (declines included) and to keep failed calls in the timings at their elapsed time.

## Deviations
- 2026-11-28T12:40:00Z — Added a `factPhrase` attribute to EvaluationCase (the catalogue lists four fields) so the samples can be checked offline against expected pages (BR20.3).

## Tradeoffs
- 2026-11-28T12:40:00Z — An interrupted run can leave uploaded samples behind; chose not to delete by file name so the owner's own uploads are never at risk.

## Open questions
- 2026-11-28T12:41:00Z — Reviewer follow-ups (READY, iteration 1; reviewed files left unedited) to settle in later stages: (1) say which build owns the BR25.1 and BR25.2 checks, since the module is outside `mvnw verify`; (2) decide whether a 503 at the warm-up gets one retry; (3) validate the warm-up question's length and non-blank in the same check as BR20.1; (4) define PDF text normalisation (whitespace, line breaks, hyphenation) before the fact-phrase match; (5) map citations to samples by documentId through the library entries, and define a report line for a cited id outside the run; (6) add an upload request timeout, handle a lost upload response, and give an unexpected crash an exit status.
