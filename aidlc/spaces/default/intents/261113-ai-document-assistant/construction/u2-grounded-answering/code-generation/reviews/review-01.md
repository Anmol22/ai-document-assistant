## Review

**Verdict:** READY
**Reviewer:** aidlc-architecture-reviewer-agent
**Date:** 2026-11-15T11:51:30Z
**Iteration:** 1
**Verdict Dictated:** no

### Findings

| ID | Severity | Location | Finding | Required action | Status |
|---|---|---|---|---|---|
| R-01 | Major | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u2-grounded-answering/code-generation/unit-test-instructions.md > commands 1 to 4 (lines 14, 18, 22, 26) | The documented Windows PowerShell commands do not run as written. Run verbatim in PowerShell, command 3 failed with "Invoke-Expression : Missing argument in parameter list", because the unquoted comma-separated `-Dtest=A,B,...` and `-Dit.test=...` values are parsed as PowerShell arrays. The same command ran green only after I quoted the `-D` arguments. A developer following the instructions cannot reproduce the Red, Green or full-unit runs. | Quote every `-D...` argument in the Windows examples, for example `"-Dtest=A,B" "-Dsurefire.failIfNoSpecifiedTests=false"`. Keep the unquoted form only in the Linux/macOS note. | New |
| R-02 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u2-grounded-answering/code-generation/source-manifest.json > writes entry `CON` | The manifest lists the path `CON` as a written file. `CON` is a Windows reserved device name, and `code-summary.md` says the stray file was deleted (`ls CON` confirms it does not exist). The entry is stale and unrelated to the unit's source. | Remove the `CON` entry (a deletion needs no write claim). Keep a "deleted" note in `code-summary.md` only. | New |
| R-03 | Minor | src/main/java/dev/docassistant/answering/CitationAssembler.java > excerpt() | The excerpt is cut with `substring(0, excerptLength)` in UTF-16 units. A surrogate pair (emoji or supplementary-plane character) at the cut can leave a lone high surrogate in the cited excerpt that is returned in the JSON response. The question validator counts code points, so this is inconsistent. | Cut on a code-point boundary, for example with `offsetByCodePoints`, and add a test with a supplementary character at the cut. | New |
| R-04 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u2-grounded-answering/code-generation/code-summary.md > Result table | The 269 unit tests, 36 integration tests and 93.11% coverage are claims with no run in this review. I ran the 10-class unit subset only, and it passed. The integration tests, JaCoCo gate and `scripts/verify-unit.ps1` were not re-run here. | The person should weigh this. Confirm the full `verify` output and the live smoke run at the Unit checkpoint. | New |

### Validation Tool Results

| Tool | Result | Interpretation |
|---|---|---|
| Unit command 3 (10 test classes), as written | FAIL: PowerShell parse error "Missing argument in parameter list" | The command text is not runnable in PowerShell. See the Major finding. |
| Unit command 3 with quoted `-D` arguments | PASS (exit 0, no failures; log output shows the expected outcomes, with no document, chunk or question text in the logs) | The 10 classes are green. This is consistent with the claimed behaviour of the interpreter, gateway failure kinds, LLM_BUSY and ProblemHandler. |
| aidlc engine sensor-traceability | PASS: no gaps, orphans or invalid targets, 0 findings | Traceability is complete. |
| scripts/verify-unit.ps1 | NOT RUN | Needs live LM Studio and a Docker rebuild. It runs at the Unit checkpoint. |

### Summary

I attempted to refute the design by checking five things. The gateway-only rule holds: the only model and HTTP-client imports outside `gateway` are the Spring AI PDF reader in u1's ingestion code. The decline and label handling follows BR8.2 to BR8.6. The scan settings are applied with `SET LOCAL` inside a read-only transaction. No log line carries question, chunk or answer text. The 64 KB body limit runs after the API key filter. No Critical defect was found. The unit is implementable and the targeted tests are green, but the documented test commands do not run in PowerShell as written and should be corrected.
