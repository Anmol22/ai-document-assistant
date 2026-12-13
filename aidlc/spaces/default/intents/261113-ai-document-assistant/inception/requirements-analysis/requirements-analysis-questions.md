# Requirements Analysis Questions

Inputs: `ideation/intent-capture/intent-statement.md`, `ideation/scope-definition/scope-document.md`, `inception/practices-discovery/team-practices.md`, and the feasibility constraint register and RAID log. Most requirements are already settled there; these questions cover only what is still open.

## Q1. [Product owner] What is the largest PDF a single upload may be?

Why it matters: your library tops out around 800 pages per PDF, and an upload above the limit is rejected immediately with a clear error instead of tying up ingestion.

A. 50 MB per file
B. 100 MB per file
C. 200 MB per file
D. No size limit, only the 800-page guidance
X. Other (please specify)

[Answer]: A. 50 MB, set in your external config so it's easy to raise. Spring Boot's own upload limits default to only 1 MB per file and 10 MB per request, so those need raising as well.
**Mode:** chat

## Q2. [Product owner] Can a question be limited to particular documents?

Why it matters: with 50 documents in a shared library, a teammate may want answers from one manual only.

A. Optional: the request may name document IDs, otherwise the whole library is searched
B. No: every question always searches the whole library in v1
C. Not yet decided
D. Not applicable
X. Other (please specify)

[Answer]: A. Yes, allow an optional list of document IDs. It's only a metadata filter. One catch: with pgvector's HNSW index, a narrow filter can quietly return fewer chunks than you asked for. Iterative index scans, added in pgvector 0.8, fix that, so turn them on.
**Mode:** chat

## Q3. [Product owner] What should each citation in an answer contain?

Why it matters: a short excerpt lets the reader check the claim without opening the PDF. Excerpts are returned to the caller but never logged, per your logging rule.

A. Document ID, file name, page number, and a short excerpt (about 200 characters) of the supporting chunk
B. Document ID, file name and page number only
C. A, plus the retrieval similarity score
D. Not yet decided
X. Other (please specify)

[Answer]: A. A short excerpt, but no similarity score. People read the score as how confident the answer is, which it isn't, and the numbers change if you switch embedding models. Log the scores with chunk IDs instead. That keeps to your rule against logging text and helps you tune the threshold.
**Mode:** chat

## Q4. [Product owner] Which languages must documents and questions support?

Why it matters: the embedding and chat models you choose in LM Studio must handle them, and the evaluation set must test them.

A. English only
B. English plus another specific language (please name it)
C. Any language the chosen models support, with English as the tested language
D. Not yet decided
X. Other (please specify)

[Answer]: C. Whatever the model supports, with English as the tested language. It needs no extra code. If you ever add another language, the embedding model is usually what fails first, and switching it means re-embedding every document.
**Mode:** chat

## Q5. [Developer] Should the API publish a machine-readable description with a browsable page?

Why it matters: an OpenAPI description (for example via the open-source springdoc library) makes the endpoints self-documenting for teammates and for the README.

A. Yes: OpenAPI description plus a browsable Swagger UI page, both behind the API key
B. Yes, but the OpenAPI description only, without the browsable page
C. No: document the endpoints in the README only
D. Not yet decided
X. Other (please specify)

[Answer]: X. OpenAPI plus Swagger UI. One springdoc dependency gives you both, and since v1 has no web UI, Swagger is how your teammates will try it out. Your API key rule needs an exception for the docs pages, though, or they won't load in a browser.
**Mode:** chat

## Consolidated Summary Confirmation

Does this all look correct before I generate the artifact?

- Upload limit: 50 MB per file, set in external configuration. Spring Boot's multipart limits (1 MB per file and 10 MB per request by default) are raised to match. A larger upload is rejected immediately with a clear error.
- Scoping: a question may carry an optional list of document IDs, applied as a metadata filter, otherwise the whole library is searched. pgvector 0.8 iterative index scans are enabled so a narrow filter still returns the requested number of chunks.
- Citations: document ID, file name, page number and a short excerpt (about 200 characters). No similarity score in the response. Scores are logged with chunk IDs, never text, to help tune the relevance threshold.
- Languages: whatever the chosen models support, with English as the only tested language. The README notes that changing the embedding model means re-embedding every document.
- API docs: OpenAPI description plus Swagger UI via springdoc. The docs pages (the Swagger UI page and the OpenAPI description) load without the API key, but every data endpoint, including calls made from Swagger, still needs it.
- This amends the confirmed rule "require the API key on every endpoint except health": the exemptions become health plus the docs pages.
- Defaults I'll write in, which you can correct at review:
  - Re-uploading a file whose earlier upload failed or was deleted is accepted.
  - Deleting a document that is still processing cancels and removes it.
  - Instructions inside a PDF never change the system's instructions.
  - A PDF with no extractable text ends as failed with a clear reason.

- Looks correct
- Request changes

[Answer]: Looks correct
