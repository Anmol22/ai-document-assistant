# Observability Design: u2-grounded-answering

Sources: `construction/u2-grounded-answering/nfr-requirements/observability-requirements.md` and `security-requirements.md` (NFR8.5, NFR8.6), `construction/u2-grounded-answering/functional-design/rules.md` (BR10.1), `inception/contract-design/contract-summary.md` (C2), and `nfr-design-questions.md` (Q1).

## 1. Log events

Each question writes structured key=value lines through SLF4J. The request ID comes from the MDC: u1 sets a per-request ID, and u4 propagates it from the `X-Request-Id` header.

| Event | Level | Fields | Requirement |
|---|---|---|---|
| `retrieval.source` | INFO | `chunkId`, `score` (4 decimals), `label` | NFR8.8 |
| `retrieval.below_threshold` | DEBUG | `chunkId`, `score` | NFR8.8 |
| `question.completed` | INFO | `outcome`, `reason` (one of `below_threshold`, `declined`, `no_valid_label`, `blank_reply`, `truncated`, `no_searchable_documents`, or `-`), `retrieved`, `qualifying`, `cited`, `invalidLabels`, `scopeMs`, `embedMs`, `searchMs`, `chatWaitMs`, `chatMs`, `totalMs` | NFR8.7 |
| `question.failed` | WARN | `step` (`embedding`, `chat_queue`, `chat`), `kind` (`timeout`, `connection`, `http_status`, `malformed`, `busy`), `durationMs` | NFR8.9 |
| `question.rejected` | INFO | `code` (`INVALID_QUESTION`, `UNKNOWN_DOCUMENT_IDS`, `MALFORMED_REQUEST`), `unknownCount` when relevant | NFR8.5 |

**Never logged, at any level:**
- question text;
- chunk text;
- excerpts;
- the model's reply;
- the answer;
- the API key;
- the SDK's exception messages (NFR8.10).

## 2. Log-safety test (NFR8.6, NFR8.10)

`LogSafetyIT` (u1) is extended:

- **Setup.** The root logger is set to DEBUG, then three sentinels are planted: a question `SENTINEL-Q-…`, a chunk text `SENTINEL-C-…` and a fake model reply `SENTINEL-R-… [S1]`.
- **Paths driven.**
  - answered;
  - below-threshold;
  - declined;
  - no valid label;
  - truncated;
  - `503`;
  - `429`;
  - every `400`.
- **Assertion.** No captured log line and no response `detail` contains any sentinel.

## 3. Threshold calibration support

The `retrieval.source` and `retrieval.below_threshold` lines give u5's evaluation run the score of every retrieved chunk with its chunk ID. That data recalibrates the 0.55 threshold before release (functional design Q1), with no text leaving the logs.

## 4. Metrics, tracing, alerting

- **Metrics.** None in v1. `question.completed` timings feed the u5 p95 report.
- **Tracing.** None. The request ID correlates lines.
- **Alerting.** None. The u4 health endpoint reports LM Studio reachability. A run of `429` lines in the log is the signal that concurrency is the bottleneck (scalability-design §5).
