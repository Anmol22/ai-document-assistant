# Performance Design: u3-ingestion-lifecycle

Sources: `construction/u3-ingestion-lifecycle/nfr-requirements/performance-requirements.md` (NFR1.8–NFR1.10, NFR6.7, NFR6.8) and `scalability-requirements.md`, `construction/u3-ingestion-lifecycle/nfr-requirements/reviews/review-01.md` (R-04), `construction/u3-ingestion-lifecycle/functional-design/functional-spec.md` (WF-U, WF-I, WF-L), `nfr-design-questions.md` (Q1 = A), and the Spring AI 2.0.2 `PagePdfDocumentReader` source.

## 1. Upload path (NFR1.8, NFR1.9)

The upload runs in this order, so the cheap checks come first and the service writes nothing until the document is accepted:

| Step | Work | Cost for 50 MB |
|---|---|---|
| 1 | The framework spools the multipart body to `<uploadTempDir>/multipart` (security-design §3). Over the limit, it stops reading and the service answers `413` | Disk write at SSD speed |
| 2 | Read the first 1,024 bytes of the part and look for `%PDF-`. Otherwise `415` | 1 KB read |
| 3 | Stream the part once through SHA-256 | About 0.1–0.2 s |
| 4 | Insert the `pending` row. The partial unique index answers `409` on a duplicate | One insert |
| 5 | `MultipartFile.transferTo(<uploadTempDir>/<id>.pdf)`. The spool is on the same file system, so this is a rename, not a copy | Constant |
| 6 | Put the document ID on the queue and answer `202` | Constant |

- **Interpretation of NFR1.9 ("without writing anything").** The service writes no row and no file on a rejection. The framework's own spool from step 1 exists for the length of the request and is deleted when the request ends (security-design §3). This is recorded in the diary.
- **NFR1.8 measurement (R-04).** The unit and integration suites assert the behaviour, not the time: a test with a blocked fake gateway asserts `202` while the document is still `pending` or `processing`. The 2 s figure is a measured acceptance check: Build and Test uploads a 50 MB sample to the running stack on the reference laptop and reads `document.accepted durationMs`. Its result goes into the build-and-test record. A timing assertion inside `mvnw verify` would be flaky on a busy laptop, so there isn't one.

## 2. Listing (NFR1.10)

`GET /documents` runs one query on `documents` ordered by `uploaded_at DESC, id`, served by a new index on `uploaded_at` in `V2`. It never touches `chunks`. The chunk count shown for each document is the stored `chunk_count` column written by the ready transaction, not a `COUNT(*)`.

## 3. Ingestion memory (NFR6.7)

- The queue holds `UUID`s only (scalability-design §1). Bytes wait on disk.
- One worker holds one PDF in memory while extracting. The reader is built over a `FileSystemResource` for `<uploadTempDir>/<id>.pdf`, so the worker doesn't also keep a `byte[]`. PDFBox's `RandomAccessReadBuffer` still reads the whole file into memory: that copy is the one in-memory copy NFR6.7 allows.
- **Heap budget per worker (worst case):** the file (at most `maxUploadSize`, 50 MB), PDFBox's object graph (typically one to three times the file), extracted text (at most `maxExtractedChars`, 20 million characters, about 40 MB), then chunks and one batch of vectors (small). That is roughly 300 MB at concurrency 1. The container's heap is sized for it: u6 documents `JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75` with at least 1 GB for the service container.
- The "mixed memory budget" in NFR7.8 and the tech-stack row is **not** built. Spring AI's reader doesn't expose PDFBox's memory settings, and a scratch file would be a second confidential copy (review R-01). The real bound is the one above. This is recorded as a deviation.

## 4. Extraction limits (Q1 = A)

Three settings in `IngestionProperties`, each validated at startup as positive:

| Setting | Default | Checked |
|---|---|---|
| `ingestion.max-pages` | 2,000 | Right after parsing, before any text is extracted (`document.getNumberOfPages()`) |
| `ingestion.max-extracted-chars` | 20,000,000 | After each page, on the running total |
| `ingestion.extraction-timeout` | 5 min | After each page against a deadline, and by the watchdog (reliability-design §3) |

- **Per-page hook.** `PdfPageExtractor`'s reader subclass overrides the protected `toDocument(String, int, int)`, which the reader calls once per page with `pagesPerDocument = 1`. The override checks the character total, the deadline and the cancellation flag, and throws a typed `ExtractionLimitException(limit)` or `ExtractionCancelledException`. u1's text output is unchanged, because the same layout stripper still produces the text.
- Hitting any limit ends `failed(UNREADABLE_PDF)` and the worker takes the next document.
- **Tests** set the limits low (for example 3 pages, 500 characters, 200 ms) over small committed sample PDFs. The time limit test uses an injected clock or a slow page hook, so no test waits minutes.
- **Headroom.** The largest real document is about 800 pages (NFR6). Even at 5,000 characters a page that is 4 million characters, well under the caps.

## 5. Cancellation latency (NFR6.8, R-04)

The worker checks the cancellation flag (the row is gone or no longer `processing`):

- between pages during extraction (§4);
- before each embedding batch (default 32 chunks);
- before the ready transaction, which also re-reads the row under a lock (reliability-design §2).

| Phase at deletion | Worst-case time until the worker stops |
|---|---|
| Extracting | One page, bounded by the 5 min deadline |
| Embedding, typical | One batch, a second or two with a loaded model |
| Embedding, LM Studio failing | One batch with its retries: 3 × 60 s read timeout + 0.6 s backoff, about 181 s |

The delete itself returns `204` at once in every case. The stated bound for NFR6.8 is "the batch in flight, including its retries", not a fixed time.
