# Security Requirements: u4-access-operations

Sources: `inception/requirements-analysis/requirements.md` (NFR2, NFR7, NFR8, FR5.1 to FR5.3, FR6.1, FR6.3, FR8), `construction/u4-access-operations/functional-design/rules.md` (BR16, BR17, BR18, BR19) and `functional-spec.md`, `inception/contract-design/contract-summary.md` (C1, C2), and the affirmed project rules in `memory/project.md`.

## Threat considerations

| Threat | Why it matters here | Mitigation |
|---|---|---|
| Reaching a data endpoint through an unusual spelling of an exempt path | The exemption list is the one hole in the key check | NFR7.10, NFR7.11 |
| Learning which key part was wrong, or which paths exist | A shared key can be guessed | NFR7.12 |
| The key kept in a browser or written to a log | One shared secret protects everything | NFR7.13, NFR8.17 |
| Another management endpoint exposing configuration | Spring's management endpoints can list settings and environment | NFR7.14 |
| A hostile request ID written into a log line | The ID comes from the caller | NFR7.15 |
| The service reachable from other machines | The port is the whole attack surface | NFR7.16 |
| Document or question text echoed in an error or the API description | Project rule: never expose content | NFR7.17, NFR2.6 |
| Documentation page calling out to another host | Would leak that someone opened the page, and could load unreviewed code | NFR2.6 |

## Requirements

| ID | Requirement | Verified by |
|---|---|---|
| NFR7.10 | The key check fails closed: a request is exempt only when its method, plain-address test and path all match an entry of the five-entry list (BR16.3). The list is asserted exactly by a test, so adding or removing an entry fails the build | Test that reads the list and compares it with the five entries; a test that adds an entry in memory fails the comparison |
| NFR7.11 | Spellings of exempt paths that are not plain still need the key: `/actuator/health;x=1`, `/actuator//health`, `/actuator/./health`, `/actuator/%68ealth`, `/swagger-ui/../api/v1/documents`, an upper-case path, and every non-`GET`/`HEAD` method on an exempt path. The prefix test uses the normalized path after the plain-address check | Parameterized test: each of these without a key returns `401`, and `/swagger-ui/../api/v1/documents` never reaches the documents endpoint |
| NFR7.12 | The `401` body, status and headers are identical for a missing, empty, short, long and wrong key, and for an unknown path without a key. There is no `WWW-Authenticate` header (BR16.4) | Test comparing the five responses byte for byte apart from the request ID |
| NFR7.13 | Swagger UI does not persist the key in browser storage (BR16.6) | Test of the served UI configuration: `persistAuthorization` is false |
| NFR7.14 | Only `/actuator/health` is reachable. No other management endpoint is exposed, health groups and sub-paths are off, and health shows no details (BR18.2) | Test: `/actuator`, `/actuator/env`, `/actuator/info`, `/actuator/health/db` and `/actuator/health/liveness` return `401` without a key and `404` with one |
| NFR7.15 | A caller's request ID is used only when it matches `[A-Za-z0-9._-]{1,64}`. Anything else is replaced and never written to a log, so a caller cannot add lines or fields to the log (BR17.1) | Test with an ID containing a line break, a quote, a space, 65 characters and a repeated header |
| NFR7.16 | The Compose file publishes the service port on `127.0.0.1` only and publishes no database port (BR16.7, NFR7) | Test that parses `docker-compose.yml` and asserts the `ports` entries |
| NFR7.17 | No error body, health body or API description contains a stack trace, exception class name, exception message, file path, configuration value, or text from a request or document (BR19.3, BR18.2) | Test with sentinel values in a question, a file name and a configuration setting: none appears in any response |
| NFR2.6 | This Unit adds no outbound network client. The documentation page and its description load from files inside the application, and the page makes no call to another host. The architecture test that restricts model calls to the gateway stays green (u1 BR5.6) | Architecture test; manual check of the page's network requests with the network blocked |

## Compliance

No formal regulation applies (C-02). Confidentiality is met by NFR7.15 to NFR7.17 and NFR2.6, and the secret-handling project rules by NFR7.13 and NFR8.17.
