# Functional Design Questions: u3-ingestion-lifecycle

Inputs: `inception/units-generation/unit-of-work.md` (U3), `unit-of-work-story-map.md` (US2.3–US2.9, US3.1–US3.3), `inception/user-stories/stories.md`, `inception/requirements-analysis/requirements.md` (FR1.2–FR1.5, FR2.5, FR2.7–FR2.11, FR3.1–FR3.4), `inception/domain-design/components.md`, `inception/contract-design/contract-summary.md` (C1, C2, C4), and the code u1 already built (upload, background worker, atomic ready switch, typed failure reasons).

The requirements settle most of this Unit. These five gaps affect behaviour you would notice.

## Q1. [Architect] Where does an uploaded PDF wait while it is `pending`?

Why it matters: today the u1 skeleton keeps each pending upload's bytes in memory until the worker gets to it. With one document processed at a time (FR2.11) and uploads of up to 50 MB, ten queued uploads hold about 500 MB of memory, and a burst could exhaust the container.

A. Write each accepted upload to a server-named temporary file in a configured directory inside the container, and keep only the file path in the queue. Delete the file when processing ends, fails or is cancelled. On restart, pending documents become `INTERRUPTED` (FR2.10) and leftover temporary files are removed (recommended)
B. Keep the bytes in memory, but cap the queue (for example 5 pending uploads) and reject further uploads with a new `503` "upload queue full" code
C. Store the uploaded bytes in the database until they are processed
X. Other (please specify)

[Answer]: A. Temp file per upload, queue the path only; delete on end/fail/cancel, sweep leftovers at restart. Keeps memory flat regardless of queue depth.
**Mode:** chat

## Q2. [Architect] How is a duplicate upload that races with the first one handled?

Why it matters: duplicates are found by the file's SHA-256 hash (FR1.5). Two identical uploads arriving at the same moment can both pass an "is there one already?" check unless the database enforces it.

A. Add a forward-only migration with a partial unique index on the content hash for documents that are `pending`, `processing` or `ready`. The loser of a race gets the same `409` with the existing document's ID. Failed and deleted documents don't count (recommended)
B. Check in the application only and accept the rare race
X. Other (please specify)

[Answer]: A. Partial unique index on content hash over (pending, processing, ready); race-safe at the DB level, loser gets 409 with the existing ID. Confirmed: a deleted doc's hash is freed for re-upload.
**Mode:** chat

## Q3. [Architect] Which file types does the upload accept before the `%PDF-` signature check?

Why it matters: FR1.2 checks both the content type and the signature. Clients differ: browsers and Swagger UI send `application/pdf`, but `curl -F` and some tools send `application/octet-stream` or nothing.

A. The `%PDF-` signature (within the first 1,024 bytes, as PDF readers allow) is the authority. The declared content type must be `application/pdf`, `application/octet-stream` or missing; anything else, such as `image/png`, is `415` (recommended)
B. Require exactly `application/pdf` and the signature
X. Other (please specify)

[Answer]: X. Decide on the %PDF- signature in the first 1 KB, ignore the declared Content-Type so curl/octet-stream uploads work; 415 otherwise.
**Mode:** chat

## Q4. [Architect] When a document is deleted while it is being processed, when does processing stop?

Why it matters: FR3.4 requires that a cancelled document never becomes searchable. The u1 code already guarantees that: the final "store chunks and mark ready" step finds the row gone and stores nothing. But an 800-page document can take minutes to embed, and that work would continue for nothing while other uploads wait.

A. The delete removes the document and its chunks at once (`204`). The worker checks whether its document still exists between embedding batches and stops early when it is gone, logging the cancellation by ID (recommended)
B. Let the worker finish and discard its result at the final step
X. Other (please specify)

[Answer]: A. Delete returns 204 immediately, worker checks the cancel flag between embedding batches and stops early. Safe because a cancelled doc can never become searchable.
**Mode:** chat

## Q5. [Architect] Which embedding failures during ingestion are retried?

Why it matters: the requirements and an earlier decision differ. FR2.9 says ingestion retries when LM Studio "is unreachable or returns an error". The u1 decision (ADR-008, your answer at NFR design) retries connection errors only, for every model call. AC2.8.1 expects a document to still become `ready` when LM Studio "fails once and then recovers".

A. Ingestion embeddings also retry server errors (HTTP 5xx and 429), with the same 2 retries at 200/400 ms. Questions keep connection-only retries. Timeouts and other 4xx are never retried (recommended: ingestion runs in the background, so a retry costs no one a wait)
B. Keep connection-only retries everywhere, and read FR2.9's "returns an error" as covered by `EMBEDDING_UNAVAILABLE` after one attempt
X. Other (please specify)

[Answer]: A with one change. Ingestion retries 5xx server errors and connection errors (twice, 200/400 ms); questions stay connection-only. Do NOT retry 429 on a fixed delay: 429 is backpressure, and retrying it after 200 ms fights the backpressure instead of honoring it. On a 429 the batch fails and the document goes to failed. (Deferred to an ADR: if 429 is ever retried, honor its Retry-After header rather than a fixed delay.)
**Mode:** chat
