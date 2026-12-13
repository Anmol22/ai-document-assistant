## Review

**Verdict:** READY
**Reviewer:** aidlc-architecture-reviewer-agent
**Date:** 2026-11-15T12:14:20Z
**Iteration:** 1
**Verdict Dictated:** no

### Findings

| ID | Severity | Location | Finding | Required action | Status |
|---|---|---|---|---|---|
| R-01 | Major | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u3-ingestion-lifecycle/nfr-requirements/security-requirements.md > NFR7.8; tech-stack-decisions.md > PDF parsing | NFR7.8 and the tech-stack row require a "mixed memory budget" (memory up to a limit, then a scratch file) for PDF parsing. The existing `src/main/java/dev/docassistant/ingestion/PdfPageExtractor.java` builds Spring AI's `PagePdfDocumentReader` over a `ByteArrayResource` (u1 NFR7.3, "never on a file path") and exposes no memory-budget setting. As written the requirement cannot be met without replacing the reader or loading PDFBox directly, and no such change is recorded. A scratch file would also put confidential bytes on disk outside `uploadTempDir`, which contradicts NFR2.5 ("only in the temporary directory", swept at startup) | Either drop the memory-budget claim and state the real bound (at most one `maxUploadSize` PDF in memory per worker, matching NFR6.7), or name the reader change needed and place any scratch file inside `uploadTempDir` so NFR2.5 cleanup and startup sweep cover it | New |
| R-02 | Major | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u3-ingestion-lifecycle/nfr-requirements/security-requirements.md > Threat table "A malicious PDF (zip bombs, deeply nested objects)" and NFR7.8 | The threat table lists decompression bombs and deep nesting, but the only mitigation is the memory budget plus catching a parse failure. Nothing bounds CPU time, page count or extracted-text size. A small PDF that expands to a huge text stream would hold the single worker at concurrency 1 and block every queued upload. NFR7.8's "out-of-budget PDF ends failed(UNREADABLE_PDF)" has no measurable budget and no test | Add a measurable limit (maximum page count or maximum extracted characters, or a per-document processing timeout) that ends `failed(UNREADABLE_PDF)`, with a test using a crafted oversized PDF. Alternatively record the residual risk as accepted | New |
| R-03 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u3-ingestion-lifecycle/nfr-requirements/security-requirements.md > NFR7.6 and NFR2.5 | NFR7.6 relies on the framework's multipart handling, which may spool parts above its threshold to the container's own temp location. That is a second confidential copy not covered by NFR2.5's "only in uploadTempDir" statement | State the multipart spool location and threshold, and confirm it is removed at request end, or word NFR2.5 to allow the transient framework spool | New |
| R-04 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u3-ingestion-lifecycle/nfr-requirements/performance-requirements.md > NFR1.8 and NFR6.8 | NFR1.8 sets "under 2 s for 50 MB" but its check only logs the duration, with no assertion. NFR6.8's "one batch" stop bound ignores that a batch can take up to the 60 s read timeout plus retries | Make NFR1.8 a measured acceptance check on the reference laptop, and state the worst-case cancellation latency as batch time plus retries | New |

### Validation Tool Results

| Tool | Result | Interpretation |
|---|---|---|
| aidlc engine sensor-traceability --stage nfr-requirements | `{"pass":true,"gaps":[],"orphans":[],"missing_from_table":[],"missing_from_upstream_ids":[],"invalid_entries":[],"invalid_targets":[],"findings_count":0}` | Traceability is structurally clean; the findings above are about feasibility, not IDs |

### Summary

The targets trace cleanly to the functional design and the reliability, scalability and observability sets are implementable. The main weakness is the PDF-parsing hardening: the memory-budget requirement does not match the existing in-memory reader and conflicts with the disk-confidentiality rule, and no CPU or size bound backs the malicious-PDF threat. These are two Major findings, so the verdict is READY, but both should be resolved before Code Generation.
