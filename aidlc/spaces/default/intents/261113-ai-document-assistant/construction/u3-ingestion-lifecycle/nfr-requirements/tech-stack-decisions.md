# Tech Stack Decisions: u3-ingestion-lifecycle

Sources: the u1 stack (unchanged), `inception/requirements-analysis/requirements.md` (FR1.3, FR1.5, FR2.8), `construction/u3-ingestion-lifecycle/functional-design/functional-spec.md` and `rules.md`, and `inception/contract-design/contract-summary.md` (C3, C4, C5).

u3 adds no new library or runtime.

| Area | Decision | Rationale |
|---|---|---|
| Multipart limits | `spring.servlet.multipart.max-file-size` and `max-request-size` are derived from `ingestion.max-upload-size` (request size = limit + 1 MB of form overhead). `MaxUploadSizeExceededException` maps to `413 FILE_TOO_LARGE` in the central handler | FR1.3, AC2.4.2. The framework never rejects a legal upload first, and the service owns the message |
| Temporary storage | `java.nio.file.Files` writes to `ingestion.upload-temp-dir` (default `${java.io.tmpdir}/docassistant-uploads`), with no extra library. The directory is created and emptied at startup | BR13.1, BR14.2 |
| Duplicate enforcement | Flyway migration `V2__active_content_hash_unique.sql` adds a partial unique index on `documents(content_hash) WHERE status IN ('pending','processing','ready')`. A unique-violation SQLState `23505` on insert maps to `409 DUPLICATE_DOCUMENT` | BR12.3, NFR7.9. Partial unique indexes are standard PostgreSQL |
| PDF parsing | The u1 PDF reader (Apache PDFBox underneath Spring AI's page reader) runs with a mixed memory budget (main memory up to a limit, then a scratch file). An encryption or parse exception maps to `UNREADABLE_PDF` | NFR7.8, FR2.8 |
| Retry profiles | `ModelGateway.embed(List<String>, RetryProfile)` with `INGESTION` (connection errors and 5xx) and `QUERY` (connection errors only). The existing retry loop takes the profile's predicate. It is an additive change to contracts C3 and C5 | BR13.6, NFR12.11 |
| Cancellation | `Ingestion.process(pdf, fileName, BooleanSupplier stillWanted)` batches embeddings itself and returns `IngestionResult.Cancelled`, an additive C3 change | BR15.4 |
