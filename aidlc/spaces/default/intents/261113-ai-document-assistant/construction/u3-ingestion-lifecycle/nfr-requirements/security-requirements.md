# Security Requirements: u3-ingestion-lifecycle

Sources: `inception/requirements-analysis/requirements.md` (NFR2, NFR7, NFR8, FR1.2–FR1.6, FR6.3), `construction/u3-ingestion-lifecycle/functional-design/rules.md` (BR11, BR12, BR13.1, BR15.5) and `functional-spec.md`, `inception/contract-design/contract-summary.md` (C1, C2), and the affirmed project rules in `memory/project.md`.

## Threat considerations

| Threat | Why it matters here | Mitigation |
|---|---|---|
| Path traversal or overwrite through the uploaded file name | The file name is user-controlled | NFR7.5 |
| Resource exhaustion by large or many uploads | 50 MB uploads on a laptop | NFR7.6, NFR6.7 |
| A non-PDF payload reaching the PDF parser | Parser attack surface | NFR7.7 |
| A malicious PDF (zip bombs, deeply nested objects) | A PDF is untrusted input | NFR7.8 |
| Confidential bytes left on disk | Uploaded documents are confidential | NFR2.5 |
| File names or content in logs and errors | Project rule: never log document text | NFR8.11 |
| Duplicate-check bypass by a race | Library integrity | NFR7.9 |

## Requirements

| ID | Requirement | Verified by |
|---|---|---|
| NFR7.5 | The temporary file name is the server-generated document ID only, inside a fixed directory. The uploaded file name is never used in any path, never resolved, and kept as metadata only (BR13.1, FR1.6) | Test with `../../etc/passwd.pdf` and `CON.pdf` as file names: the file lands at `<tempDir>/<uuid>.pdf` |
| NFR7.6 | The framework's multipart limits are derived from `maxUploadSize`, so a body over the limit is refused while it is being read, before it is fully buffered. The service, not the servlet container, answers `413` with the limit named (BR11.2, AC2.4.2) | MockMvc test at 49 MB (`202`) and 51 MB (`413`), with the limit set lower in the test for speed |
| NFR7.7 | Only bytes with `%PDF-` in the first 1,024 bytes reach the PDF parser. The declared content type is ignored (BR11.3) | Unit tests: a renamed `.docx`, a PNG, a signature at offset 0, at offset 900 and at offset 1,100 |
| NFR7.8 | PDF parsing has a memory budget: the parser buffers in memory up to a limit, then in a scratch file. A parser failure or an out-of-budget PDF ends `failed(UNREADABLE_PDF)`, and the worker survives | Test with a corrupt PDF and an encrypted PDF; code review of the parser settings |
| NFR7.9 | Duplicate detection is enforced by a database uniqueness rule over active documents, so two concurrent identical uploads cannot both be accepted (BR12.3) | Integration test: two parallel identical uploads, exactly one `202` and one `409` |
| NFR2.5 | Uploaded bytes exist only in the container's temporary directory, and only while their document is `pending` or `processing`. They are deleted on every ending and swept at startup, and they never leave the container (BR13.2, BR14.2) | Integration tests: after ready, failed and delete, the file is gone; after a simulated restart, the directory is empty |
| NFR8.11 | Upload, rejection, delete and ingestion logs carry the document ID, size, status, reason, counts and durations. They never carry the file name, the bytes or the text. Error `detail` never echoes the file name (BR15.5) | `LogSafetyIT` extended with a sentinel file name and sentinel PDF text |

## Compliance

No formal regulation applies (C-02). Confidentiality is met by NFR2.5 and NFR8.11.
