## Review

**Verdict:** READY
**Reviewer:** aidlc-architecture-reviewer-agent
**Date:** 2026-11-29
**Iteration:** 1
**Verdict Dictated:** no

### Findings

| ID | Severity | Location | Finding | Required action | Status |
|---|---|---|---|---|---|
| R-01 | Minor | scripts/evaluate.sh (whole file) | The shell twin was never run. It was checked only by text tests, and its executable bit is not recorded because the project is not under git control yet. It uses `sh "$ROOT/mvnw"` and a `sed` parse of `.env` that keeps surrounding quotes. | Run it once on a POSIX shell before the first release, or record in the unit notes that the Windows script is the only proven one. Strip quotes from the `.env` value in both scripts. | New |
| R-02 | Minor | evaluation/src/main/java/dev/docassistant/evaluation/run/TopLevelGuard.java > run(), cleanup step | Cleanup is attempted after the verdict is built and before the report prints. A crash while printing the report returns exit 2 after cleanup, so the library is clean. A cleanup crash after a passing verdict also turns the result into exit 2 with no verdict. | Document this ordering in the ADR or the unit test instructions, so an exit 2 after a full run is not read as a lost verdict. | New |
| R-03 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u5-evaluation/code-generation/code-summary.md > Deviations 1 and 10 | The Red output is recorded in code-summary.md and memory.md and not in the plan. Ten scoring files were created with a shell heredoc. Both are disclosed and the Red numbers are consistent (33 tests, 2 failures, 31 errors). | No code change needed. Keep the disclosure. | New |
| R-04 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u5-evaluation/code-generation/code-summary.md > live run, E07 | E07 was declined by the service, so the run passed NFR4 with 19 of 20, 1 above the floor of 18. A single run is one sample. | Repeat the evaluation before tagging a release and look at the retrieval threshold if E07 keeps declining. Do not lower any threshold. | New |

### Validation Tool Results

| Tool | Result | Interpretation |
|---|---|---|
| `mvnw.cmd -f evaluation/pom.xml -q verify` (re-run by me) | Completed with no failure lines and 17 surefire report files. The `endText` warning comes from a test fixture, not from the generator. | Confirms the builder's green module build. |
| Source reads | `ServiceClient`, `LibrarySession`, `CitationScorer`, `VerdictCalculator`, `Percentiles`, `RunSettings`, `QuestionRunner`, `TopLevelGuard`, `ReportPrinter`, both run scripts, `verify-unit.ps1` | No contradiction with the design (details in the Summary). |
| Untouched service | `find src pom.xml Dockerfile -newer evaluation/pom.xml` returned nothing | The service `src/`, root `pom.xml` and `Dockerfile` were not modified by this work. |

### Summary

The module matches the plan and the design, and I found nothing that blocks implementation, so the verdict is READY. The checks that matter hold in the code:

- **One deadline:** `ServiceClient.exchange` runs send plus a `readNBytes(1 MiB + 1)` read as one task. It is cancelled and its stream closed at the call's limit.
- **Redirects and key:** redirects are off, and the key goes only in the `X-API-Key` header and the process environment.
- **Report:** `ReportPrinter` prints only enumerations, numbers, ids, file names and codes.
- **Library cleanup:** `LibrarySession.cleanup` deletes only `UploadedDocument` entries and treats a 404 as gone.
- **Scoring and verdict:** BR22.2 and BR22.3 are followed exactly. The thresholds of 15.0 s, 18 and 5 of 5 are unchanged, and the p95 uses integer-arithmetic nearest rank.
- **Exit codes and Red evidence:** exit 0, 1 and 2 are set in `TopLevelGuard`. The Red evidence for the scoring tests is recorded.
- **Module gate:** `verify-unit.ps1` runs the module `verify` as a mandatory step, and the ADR states that u6 must run it too.

The findings are minor and about proof and documentation.
