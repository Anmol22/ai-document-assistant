# Observability Requirements: u2-grounded-answering

Sources: `inception/requirements-analysis/requirements.md` (NFR8, FR6.2, FR6.3), `construction/u2-grounded-answering/functional-design/rules.md` (BR10.1) and `functional-spec.md` (WF-A step A13), and `inception/contract-design/contract-summary.md` (C2).

## Logging

| ID | Requirement | Verified by |
|---|---|---|
| NFR8.7 | Each question writes one completion line: request ID, `outcome` (`ANSWERED`, `NOT_IN_DOCUMENTS`, `NO_SEARCHABLE_DOCUMENTS`), the reason for a not-found (`below_threshold`, `declined`, `no_valid_label`, `blank_reply`), retrieved, qualifying and cited counts, invalid-label count, embedding, search and chat durations in ms, and the total duration | Log-capture test per outcome |
| NFR8.8 | Each qualifying source is logged as chunk ID with its score at INFO. Chunks below the threshold are logged at DEBUG, so the threshold can be calibrated (Q1 of functional design) | Log-capture test |
| NFR8.9 | A failed question writes one line with the request ID, the failing step (`embedding` or `chat`), the failure kind (`timeout`, `connection`, `http_status`, `malformed`) and the duration. No exception message that could carry model or document text is logged | Log-capture test with the fake gateway |
| NFR8.10 | Question text, chunk text, excerpts, the model's reply and the answer are never logged at any level (project rule; extends u1 NFR8.1) | Log-capture test with sentinels at DEBUG level |

## Metrics, tracing and alerting

- **Metrics:** none in v1. The outcome counts and durations in the logs feed the u5 evaluation report, and p95 latency is measured there (NFR1).
- **Tracing:** none in v1. The request ID (FR6.2, u4) correlates log lines.
- **Alerting:** none. v1 is a laptop service with no on-call. The health endpoint (u4) reports LM Studio reachability.
