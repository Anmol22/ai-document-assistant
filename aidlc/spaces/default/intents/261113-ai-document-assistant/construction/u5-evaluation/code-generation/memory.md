<!-- INVARIANT: examples are single-line HTML comments so a fresh template parses to total=0 (MEMORY_EMPTY). Do NOT un-comment or split across lines. t100 guards this. -->
> This file is kept up to date automatically while the stage runs.

## Interpretations
<!-- example: 2026-05-29T10:14:32Z — chose REST over GraphQL; the consuming team only needs CRUD, revisit if subscriptions land -->
- 2026-11-29T05:40:00Z — Step 2 Red output (before Step 3): `-Dtest=CitationScorerTest,PercentilesTest,VerdictCalculatorTest` ran 33 tests with 2 failures and 31 errors (all UnsupportedOperationException "not implemented"; the 2 failures were the empty-input and bad-percent tests); none passed. Green after Step 3, exit 0.
- 2026-11-29T05:41:00Z — The MUST-carry review follow-up is built: each client call is one task with one deadline covering send and the bounded (1 MiB) body read; ServiceClientTest proves a stall before the headers and a stall mid-body both end at the limit with CLIENT_TIMEOUT.
- 2026-11-29T05:42:00Z — The live run (scripts/evaluate.ps1) exited 0, verdict PASS: p95 10.17 s, 0 wrong and 5/5 declined, 19 of 20 answered. E07 was declined by the service, a finding about retrieval (relevance threshold) that does not fail NFR4.

## Deviations
<!-- example: 2026-05-29T10:14:32Z — skipped the optional caching layer the stage prose suggested; the dataset is small enough that it adds risk -->
- 2026-11-29T05:43:00Z — The Red output is recorded here and in code-summary.md instead of the plan's step note, because only tick marks may change in the plan file.
- 2026-11-29T05:43:00Z — 177 module tests instead of about 90 (parameterised rows, sentinel and boundary checks); CitationScorer is not final so a test can make scoring slow; verify-unit.ps1 steps renumbered to five.
- 2026-11-29T05:44:00Z — Process: ten early scoring source files were created with a shell heredoc instead of the file-write tool; later tool edits rewrote or formatted them.

## Tradeoffs
<!-- example: 2026-05-29T10:14:32Z — picked TDD over BDD this run; the team is unit-first and the domain is well-understood -->
- 2026-11-29T05:45:00Z — Library protection is by type (sealed LibraryEntry, UploadedDocument is the only delete target, QuestionScope required by ask) at the cost of a few small types; CouldNotRunException lives in the root package to avoid a package cycle.
- 2026-11-29T05:45:00Z — Sample PDFs are written uncompressed with a fixed trailer ID so their bytes do not depend on the clock or the zlib version.

## Open questions
<!-- example: 2026-05-29T10:14:32Z — confirm the retention window with compliance before the next stage hardens the schema -->
- 2026-11-29T05:46:00Z — Should ANSWERING_RELEVANCE_THRESHOLD (0.55) be recalibrated from the evaluation run? E07 (home-energy-guide p3, curtains) was declined; repeat the run before deciding. scripts/evaluate.sh was text-checked only, not executed.
- 2026-11-29T05:46:00Z — The u6 release script must run the module's verify (ADR 0008).
