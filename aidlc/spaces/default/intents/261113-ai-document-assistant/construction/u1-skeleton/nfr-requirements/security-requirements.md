# Security Requirements: u1-skeleton

Sources: `inception/requirements-analysis/requirements.md` (NFR2, NFR7, NFR8, FR5, FR7), `construction/u1-skeleton/functional-design/rules.md` (BR5.1–BR5.6, BR1.2), `inception/contract-design/contract-summary.md` (C3, C5), and the affirmed project rules in `memory/project.md`.

## Threat Considerations

| Threat | Why it matters here | Mitigation in u1 |
|---|---|---|
| Confidential text sent to a cloud AI API by misconfiguration, for example the OpenAI client falling back to its default cloud address | This is the product's hard constraint (C-01) | NFR2.1–NFR2.3 |
| Unauthenticated access to the library on a shared network | Documents are confidential | NFR7.1 (placeholder key check; the full filter comes in u4) |
| Secrets leaking through the repository or logs | The repository will be made public later | NFR7.2, NFR8.1 |
| Path traversal through the uploaded file name | The file name is user-controlled | NFR7.3 |
| Prompt injection from document text | Document text is untrusted | Labelled, delimited chunks (BR4.2). Full injection tests come in u2 |

## Requirements

| ID | Requirement | Verified by |
|---|---|---|
| NFR2.1 | Startup fails unless both model base URLs are explicitly configured. There is no default address (BR5.1) | Startup test with each URL missing |
| NFR2.2 | Startup fails unless both base-URL hosts are on the configurable allow-list (default `localhost`, `127.0.0.1`, `host.docker.internal`) (BR5.2) | Startup test with `api.openai.com` and with an allowed host |
| NFR2.3 | Only the gateway package may reference the model client types. An architecture test fails the build otherwise (BR5.6) | ArchUnit rule in `mvnw verify` |
| NFR7.1 | Startup fails without a non-blank API key. Every data endpoint rejects requests whose `X-API-Key` is missing or wrong, comparing in constant time (BR5.3). Health and documentation exemptions and the full error rendering arrive in u4 | Startup test; endpoint test with missing, wrong and correct key |
| NFR7.2 | The API key and every other secret come only from external configuration. `.env` is git-ignored, and `.env.example` holds placeholders only | Repository check; `.gitignore` contents |
| NFR7.3 | The uploaded file name is stored as metadata only and never used to build a path. The upload is held in memory or in a server-named temporary file (BR1.2) | Test with a `../`-style file name |
| NFR8.1 | Logs never contain document text, chunk text, excerpts, questions, answers or the API key. Logs may contain IDs, counts, timings and scores | Log-capture test on the upload and question paths |
| NFR3.1 | Citations are built only from stored chunk metadata, never from model text (BR4.3). Correctness by construction supports NFR3; measured correctness is u5's | Test-first citation tests |

## Compliance

No formal regulation applies (C-02). Internal confidentiality is met by NFR2.x, NFR7.x and NFR8.1.
