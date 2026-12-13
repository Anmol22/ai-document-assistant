# Security Requirements: u5-evaluation

Sources: `inception/requirements-analysis/requirements.md` (NFR2, NFR7, NFR8, FR9.2), `construction/u5-evaluation/functional-design/rules.md` (BR20 to BR25) and `functional-spec.md`, `inception/contract-design/contract-summary.md` (C1, C2), `inception/domain-design/decisions.md` (ADR-005), and the affirmed project rules in `memory/project.md` (never log document, chunk or question text; never commit secrets; no cloud AI).

This Unit is a client. It exposes no port, stores nothing and has no users. Its security duties are to protect the one secret it holds (the API key), to touch only its own documents in a library that holds the owner's real ones, and to leak no content into its output.

## Threat considerations

| Threat | Why it matters here | Mitigation |
|---|---|---|
| The API key sent to a host other than the one the owner named | A redirect from the service address could carry the key header to another host | NFR7.18 |
| The key printed, put in an error message, a report or a file | One shared key protects every data endpoint | NFR7.19, NFR7.20 |
| The run deleting or searching a document that is the owner's own | The library holds real documents; the run is only a visitor | NFR7.21 |
| Question, answer or excerpt text written to the terminal or a log | Project rule: never log document, chunk or question text | NFR8.22 |
| Document or question text sent somewhere other than the service | Project rule: no cloud AI, no third party | NFR2.7 |
| Confidential content slipping into the committed samples or cases | The repository is meant to become public | NFR2.8 |
| A very large or hostile response exhausting the runner | The run trusts the service only as far as it must | NFR12.20 (also listed under reliability in `tech-stack-decisions.md`) |

## Requirements

| ID | Requirement | Verified by |
|---|---|---|
| NFR2.7 | The runner makes network calls to exactly one place: the address in `BASE_URL`. It uses no other outbound client, no cloud service, no LM Studio address and no telemetry. Document, question and answer text goes nowhere else (BR25.2) | Test that every request a fake service receives came from the one client class; a build test that lists the module's dependencies and imports and finds no other HTTP or AI client |
| NFR2.8 | The committed sample PDFs, their authored source text and the case file are written by the project, are public, and carry no confidential text, personal data or third-party copyright text (BR20.2) | Review at Code Generation, with the source text of each sample committed beside it so the content can be read |
| NFR7.18 | The key travels only in the `X-API-Key` header of calls to `BASE_URL`. The HTTP client never follows a redirect: a `3xx` answer is a failed call, so the key cannot reach another host | Test with a fake service that answers a redirect to a second fake host: the second host receives no request and the call is recorded as an error |
| NFR7.19 | The key appears in no output: not in the report, not in an error line, not in an exception message, not in a stack trace, not in a file. A missing or blank key is reported by setting name only (BR21.1) | Test that runs the successful path and every stop and failure path with a sentinel key and asserts the sentinel is absent from all captured output |
| NFR7.20 | No secret is committed. The module has no default key and its files hold none. The run scripts read the key from the environment, or from the uncommitted `.env` file the way the smoke scripts do, and never print it | Review; the existing `.gitignore` and `.dockerignore` rules for `.env` stay in force; a test that scans the module's committed files for the sentinel pattern of a key assignment |
| NFR7.21 | The run changes or deletes only documents it uploaded itself. Every delete names an id recorded as `uploaded` (BR21.6). Every question is scoped to the sample ids (BR21.5). No call names any other document id, and the only call that reads the wider library is the one document-list check (BR21.2) | Test with a fake service holding an unrelated document and a reused sample: after a full run, a stopped run and a run with a failing delete, the recorded calls contain no `DELETE` or question scope that names the unrelated or reused ids |
| NFR8.22 | The report and every other line the runner prints carry no question text, answer text, excerpt text or API key. Cases are named by id, failures by their stable `code` and request ID (BR22.4, BR24.5) | Test whose fake service returns marker strings in the answer, the excerpts, the problem `detail` and the `title`: none appears in captured output |
| NFR8.23 | The runner sends its own `X-Request-Id` on every call, in the form `eval-` followed by an eight-character run tag, a hyphen and the case id (for example `eval-1f3a9c2e-E07`), which the service accepts as well formed (u4 BR17.1). A failed or timed-out call is therefore findable in the service log even when no response header came back. The report prints this ID on every `ERROR` line | Test that the header is sent, matches `[A-Za-z0-9._-]{1,64}`, and appears on the error line of a timed-out call |

## Not applicable

| Inception NFR | Reason |
|---|---|
| Authentication and authorization of callers | The Unit is a client and exposes nothing. The service's own key check (u1, u4) is unchanged |
| Data at rest | The runner writes no file at run time. The committed samples are public by NFR2.8 |
| Compliance | No personal or regulated data is processed; the samples are authored public text |
