## Review

**Verdict:** READY
**Reviewer:** aidlc-architecture-reviewer-agent
**Date:** 2026-11-28
**Iteration:** 1
**Verdict Dictated:** no

### Findings

| ID | Severity | Location | Finding | Required action | Status |
|---|---|---|---|---|---|
| R-01 | Major | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u5-evaluation/nfr-design/security-design.md > section 5, first bullet | The time limits are set "where the client is built", but the body read has no time limit. The JDK HttpClient's per-request timeout only covers waiting for the response headers. A service that sends headers and then stalls the body would hang the question call past QUESTION_TIMEOUT, and the 30 s calls past 30 s. That breaks NFR12.19 ("every call has a time limit") and BR23.1/WF-Q ("if QUESTION_TIMEOUT passes first, the call is CLIENT_TIMEOUT with the timeout as its elapsed time"). The 1 MiB bound limits size, not time. The stall test in NFR12.19 covers "each kind of call" but not a stalled body | State that one deadline per call covers send plus the whole bounded body read (for example, the body read is cancelled when the call's limit passes, and the call ends as CLIENT_TIMEOUT). Add a stalled-body case to the NFR12.19 and NFR12.20 tests in the design. | New |
| R-02 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u5-evaluation/nfr-design/logical-components.md > Order and boundaries ("Only ReportPrinter and TopLevelGuard write to the terminal") | BR24.6 requires one cause line on a stop under BR20.x/BR21.x, with exit 2. The components say only ReportPrinter and TopLevelGuard print, but neither is assigned the could-not-run cause line, and ReportPrinter is last in the run order, after a stop would have left the flow | Assign the cause line (and its request ID) to a named component, for example ReportPrinter's stop path called from EvaluationMain, and show the stop route in the order. | New |
| R-03 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u5-evaluation/nfr-design/logical-components.md > Failure domains | The table has no row for the warm-up failing (BR20.4, `503 LLM_UNAVAILABLE`, stop with exit 2), and none for READY_TIMEOUT (NFR12.19 and BR21.4), which no component or design section owns | Add a warm-up row (QuestionRunner stops the run, cleanup runs, exit 2). Name LibrarySession as owner of the READY_TIMEOUT wait and its poll interval. | New |
| R-04 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u5-evaluation/nfr-design/traceability.json > coverage entries NFR9.3 and NFR3.8 | Both targets name design content that the three files do not contain. NFR9.3 says the scorer and Percentiles have "their own tests written first", but logical-components.md says nothing about test order. NFR3.8 says the check runs "in the module's own tests", but the design only places it before any call | Add a short line in logical-components.md for each (test-first for CitationScorer and Percentiles; SampleTextCheck and CaseFile run over the committed data in the module build), or retarget the entries to tech-stack-decisions.md. | New |
| R-05 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u5-evaluation/nfr-design/security-design.md > section 7, last row | The 0.25 s overhead bound is a fixed wall-clock figure for a JDK `HttpServer` fake on a laptop under load. It can make the module's own build flaky, which is also the build that must stay green for the coverage floor | Record how the bound is measured (for example, the median of several repeats, or relative to the fake delay) so the test is stable. | New |

### Validation Tool Results

| Tool | Result | Interpretation |
|---|---|---|
| Manual traceability check | PASS | All 22 expected NFR IDs (NFR1.15, 1.16, 2.7, 2.8, 3.7, 3.8, 4.1, 7.18 to 7.21, 8.22, 8.23, 9.2, 9.3, 10.2, 11.2, 12.19 to 12.23) appear in upstream_ids, and the coverage list has the same 22. Two targets (NFR9.3, NFR3.8) are only partly backed, see the Minor finding |
| Four review follow-ups | PASS | `.dockerignore`, the PDFBox pin, request IDs for calls without a case id, and the NFR1.16 bound are all settled in section 7. The request ID forms are at most 24 characters from `A-Za-z0-9-`, so they match `[A-Za-z0-9._-]{1,64}` |
| Run order against the functional spec and BR20 to BR25 | PASS | The EvaluationMain order matches the spec's steps 1 to 6. Delete is limited to the `UploadedDocument` type, questions have no scope parameter, and the client has the five C1 operations only, so ADR-005, C1 and C2 are respected. No implementation-ready code appears in the three files |

### Summary

The design is sound and traceable. Type-level separation, redirects off, key masking and the request ID forms make the security requirements achievable. The one real gap is that the time limits do not cover a stalled response body, which breaks NFR12.19 and the CLIENT_TIMEOUT behaviour. The remaining findings are small clarifications.

READY
