# NFR Design Questions: u3-ingestion-lifecycle

Inputs: `construction/u3-ingestion-lifecycle/nfr-requirements/` (all six files), `construction/u3-ingestion-lifecycle/functional-design/functional-spec.md`, `inception/contract-design/contract-summary.md`, `inception/domain-design/components.md`, and the existing `PdfPageExtractor` (Spring AI page reader over in-memory bytes).

One design gap needs your call.

## Q1. [Architect] What limits stop a hostile or pathological PDF from blocking the queue?

Why it matters: with one document processed at a time (FR2.11), a PDF crafted to be slow or huge to parse (thousands of pages, enormous text, deeply nested objects) would hold up every upload behind it. The 50 MB size limit alone doesn't prevent that. The largest real document you expect is about 800 pages (NFR6).

A. Three caps, all configurable. Hitting any one ends the document as `failed(UNREADABLE_PDF)` and the queue moves on (recommended):
   - at most **2,000 pages**;
   - at most **20 million characters** of extracted text;
   - at most **5 minutes** of extraction time, before embedding starts.

   The parser reads from the temporary file (BR13.1), not from a second in-memory copy. The test caps are set low so the tests stay fast.
B. Only a page cap (2,000), no time or text limits
C. No caps: rely on the 50 MB size limit
X. Other (please specify)

[Answer]: A

**Mode:** chat
