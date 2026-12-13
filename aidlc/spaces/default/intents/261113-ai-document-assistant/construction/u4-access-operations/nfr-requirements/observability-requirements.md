# Observability Requirements: u4-access-operations

Sources: `inception/requirements-analysis/requirements.md` (NFR8, FR6.2, FR6.3), `construction/u4-access-operations/functional-design/rules.md` (BR17, BR18.5, BR19.4) and `functional-spec.md` (WF-R), and `inception/contract-design/contract-summary.md` (C1, C2).

| ID | Requirement | Verified by |
|---|---|---|
| NFR8.16 | Every response carries `X-Request-Id`, including `401`, errors, health and documentation pages, and every error body carries the same value as `requestId` (BR17.2, BR19.1) | Test over a `200`, a `401`, a `400`, a `404` and a `500`: header equals body field |
| NFR8.17 | Every log line written while a request is served shows its request ID, which means the log pattern prints the ID field (it is configured in the logging settings, not only set in code). The API key never appears in any line (BR17.2, BR17.5) | Log-capture test: each captured line from a request contains that request's ID; none contains the key |
| NFR8.18 | One test proves the log rules with real flows and marker strings, as BR17.6 describes: question text, document text, file name and key are markers; a `401`, a malformed body and an unexpected error are forced; no marker appears in any captured line at INFO and at DEBUG | `LogSafetyIT` extended with the new flows (extends u1 NFR8.1, u2 and u3 sentinels) |
| NFR8.19 | An unexpected error logs one `ERROR` line with the request ID, the exception class name and the top five frames, and no exception message (BR17.4) | Test: an exception whose message holds a marker string logs the class and frames only |
| NFR8.20 | A change in a component's health logs one line with the component name and new status, and repeated identical results log nothing (BR18.5) | Test: ten health calls with a steady status log nothing; a change logs one line |
| NFR8.21 | Rejected requests log the method and whether a key was present, never the presented key, and never the request path's query string (BR16.4) | Log-capture test for a `401` with a marker key and a marker query string |

Metrics, tracing and alerting: none in v1. The health endpoint and the request ID are the two operating aids, matching the scope decision for this service (FR6).
