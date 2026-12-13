# Performance Requirements: u3-ingestion-lifecycle

Sources: `inception/requirements-analysis/requirements.md` (NFR1, NFR6, FR1.1, FR2.11), `construction/u3-ingestion-lifecycle/functional-design/functional-spec.md` (WF-U, WF-I) and `rules.md` (BR11–BR15), and `inception/contract-design/contract-summary.md` (C1).

No new questions were needed for this stage. The targets follow from the approved requirements and the functional design.

| ID | Requirement | Verified by |
|---|---|---|
| NFR1.8 | An accepted upload returns `202` without waiting for processing. The upload path does the checks, the hash and one temporary-file write, which is under 2 s for a 50 MB file on the reference laptop's SSD | Integration test asserting `202` before processing finishes; timing logged as `document.accepted durationMs` |
| NFR1.9 | Upload rejections (`400`, `413`, `415`, `409`) answer without writing anything. The signature check reads only the first 1,024 bytes | Unit tests; BR11.4 test asserting no row and no file |
| NFR1.10 | Listing documents reads one table ordered by upload time, with no chunk access | Code review; integration test |
| NFR6.7 | Ingestion keeps memory flat however many uploads are queued. Bytes wait on disk, and the queue holds document IDs only (BR13.1). One worker holds at most one PDF in memory while extracting | Test: 5 queued uploads, with no `byte[]` held by the queue (asserted on the queue's element type) |
| NFR6.8 | A cancelled document stops within one embedding batch (default 32 chunks) of its deletion (BR15.4) | Integration test with a slow fake gateway: deletion during processing makes fewer embed calls than the full run |
