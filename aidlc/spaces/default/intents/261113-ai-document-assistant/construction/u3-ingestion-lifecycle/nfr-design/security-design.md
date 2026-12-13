# Security Design: u3-ingestion-lifecycle

Sources: `construction/u3-ingestion-lifecycle/nfr-requirements/security-requirements.md` (NFR7.5–NFR7.9, NFR2.5, NFR8.11), `nfr-requirements/reviews/review-01.md` (R-01, R-02, R-03), `construction/u3-ingestion-lifecycle/functional-design/rules.md` (BR11–BR13, BR15.5), `nfr-design-questions.md` (Q1 = A), and the affirmed project rules in `memory/project.md`.

## 1. File names never touch the file system (NFR7.5)

- `UploadStore` is the only class that builds a path. Its one method, `pathFor(UUID id)`, returns `uploadTempDir.resolve(id + ".pdf")`. It takes no string.
- The uploaded file name is stored in `documents.file_name` and returned by the API. It is never passed to `Path`, `File` or a `Resource`.
- After resolving, `UploadStore` checks that the normalised path still starts with the normalised `uploadTempDir`, a belt-and-braces check that makes the invariant testable.
- Tests: file names `../../etc/passwd.pdf`, `CON.pdf`, `a/b.pdf` and a 300-character name all land at `<uploadTempDir>/<uuid>.pdf` and are returned unchanged as metadata.

## 2. Only PDFs reach the parser (NFR7.7)

`PdfSignature.matches(InputStream)` reads at most 1,024 bytes and looks for `%PDF-` anywhere in them. The declared `Content-Type` and the file extension are ignored. Test table: a renamed `.docx` (fails), a PNG (fails), the signature at offset 0 (passes), at 900 (passes), at 1,100 (fails), and an empty part (fails `400`).

## 3. Confidential bytes on disk (NFR2.5, review R-03)

| Copy | Location | Lifetime | Removed by |
|---|---|---|---|
| Multipart spool | `<uploadTempDir>/multipart` (`spring.servlet.multipart.location`), with `file-size-threshold: 0` so the body never sits in the heap | The request | The framework at request end. The startup sweep catches leftovers after a crash |
| Queued file | `<uploadTempDir>/<id>.pdf` (moved from the spool by a rename, performance-design §1) | `pending` and `processing` | The worker on every ending (`ready`, `failed`, cancelled), the delete endpoint, and the startup sweep |
| Parser scratch | None. No scratch file is created (performance-design §3) | — | — |

- `uploadTempDir` defaults to `${java.io.tmpdir}/docassistant-uploads`. In Docker that is the container's own file system, not a volume, so the bytes never leave the container and disappear with it.
- Both directories are created at startup with owner-only permissions where the file system supports POSIX permissions (Linux in Docker). On Windows development machines this is skipped and logged once at DEBUG.
- NFR2.5's "only in the temporary directory" therefore holds for every copy, including the framework's.

## 4. Upload size (NFR7.6)

- `spring.servlet.multipart.max-file-size = maxUploadSize` and `max-request-size = maxUploadSize + 1 MB`. A binding check at startup derives them from `ingestion.max-upload-size`, so the two settings can't drift.
- `MaxUploadSizeExceededException` maps to `413 FILE_TOO_LARGE` with the limit in MB in `detail`, in the central `ProblemHandler`.
- Tests run with the limit set to 1 MB: 0.9 MB is `202`, 1.1 MB is `413`.

## 5. Hostile PDFs (NFR7.8, review R-01 and R-02, Q1 = A)

| Threat | Control |
|---|---|
| Huge page count | `max-pages` (2,000) checked after parsing, before text extraction |
| Text explosion (a small file whose streams expand into enormous text) | `max-extracted-chars` (20 million) checked after each page |
| Slow parse or pathological page (deep nesting, many operators) | `extraction-timeout` (5 min): a per-page deadline check, plus a watchdog for a parse or page that never returns (reliability-design §3) |
| Encrypted or corrupt file | PDFBox exception → `UnreadablePdfException` → `failed(UNREADABLE_PDF)` |
| Memory exhaustion | One PDF per worker, a sized heap (performance-design §3) and the text cap. An `OutOfMemoryError` still ends the document `failed(INTERRUPTED)` (reliability-design §1) |

- Every limit ends `failed(UNREADABLE_PDF)`. The log names which limit was hit with a constant (`pages`, `characters`, `time`), never the content.
- **Residual risk (accepted, ADR).** A decompression bomb can still raise memory sharply within one page before a check runs, and a watchdog-abandoned thread keeps using CPU until PDFBox returns. Uploads need the API key, and the only caller is the trusted owner, so this is accepted and written down in `docs/adr/0006-pdf-extraction-limits.md`.
- Tests: a committed 4-page sample with `max-pages: 3`, a text-heavy sample with `max-extracted-chars: 500`, a slow-page stub for the time limit, an encrypted sample and a truncated file. Each ends `UNREADABLE_PDF`, and the next queued document still becomes `ready`.
- **u1 NFR7.3 wording.** u1 said the reader runs "never on a file path". The reader now opens `<uploadTempDir>/<id>.pdf`, a path the service generates from the ID. The intent (no user-controlled path) still holds. Recorded as a deviation.

## 6. Duplicate race (NFR7.9)

`V2__active_content_hash_unique.sql` creates a partial unique index on `documents(content_hash) WHERE status IN ('pending','processing','ready')`. `DocumentLibrary.accept` doesn't check first and then insert: it inserts and maps SQLState `23505` on that index to `409 DUPLICATE_DOCUMENT`. Two parallel identical uploads therefore give exactly one `202` and one `409`, with no window between check and insert. The `detail` names the existing document ID, never its file name.

## 7. Logs and errors (NFR8.11, NFR8.15)

- Lifecycle events carry IDs, sizes, statuses, reason codes, counts, limits and durations only (observability-design §1).
- `UploadStore` and `PdfPageExtractor` exceptions carry constant messages. Their causes are logged by class name only.
- No `detail` text echoes the file name. The `409` carries the existing ID, the `413` the limit, the `415` a constant.

## 8. Authentication and outbound traffic

The new endpoints (`GET /documents`, `DELETE /documents/{id}`) sit under the existing API-key filter. No exemption is added. u3 adds no outbound client: retries reuse the gateway's existing local-only clients.
