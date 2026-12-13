# NFR Design Questions: u1-skeleton

Inputs: `construction/u1-skeleton/nfr-requirements/` (all six files), `construction/u1-skeleton/functional-design/functional-spec.md`, `inception/contract-design/contract-summary.md`.

Nearly every pattern follows from earlier decisions: ADR-002 atomic storage, ADR-003 gateway, ADR-008 timeouts. One resilience value is still open.

## Q1. [Architect] How many times should a model call be retried after a connection error?

Why it matters: connection errors, such as LM Studio restarting, are retried; timeouts never are (ADR-003). Each retry adds delay before the caller sees an error.

A. 2 retries with capped exponential backoff of 200 ms then 400 ms, configurable (recommended)
B. 3 retries: 200 ms, 400 ms, 800 ms
C. No retries: fail fast on the first connection error
D. Not yet decided
X. Other (please specify)

[Answer]: A. 2 retries with 200/400 ms backoff, configurable. Connection errors only (LM Studio restarting/unreachable) — timeouts are never retried. Two retries cover the common case of LM Studio just having restarted; a third adds latency to an already-certain failure. Failing fast would make the app brittle against normal local restarts. One thing to set while you're here: make sure a retried-then-failed call still comes back as your standard RFC 9457 problem with a stable code like model_unavailable, not a raw stack trace. That's the kind of "LM down" handling U2 builds on, and getting the error shape right in the skeleton means U2 just reuses it.
**Mode:** chat

## Consolidated Summary Confirmation

Does this all look correct before I generate the artifact?

- Retries: 2 retries with capped backoff of 200 ms then 400 ms, configurable. Only connection errors are retried (LM Studio restarting or unreachable). Timeouts are never retried.
- Error shape in the skeleton: a call that fails after its retries surfaces as `ModelUnavailableException`. A minimal handler renders it as RFC 9457 Problem Details with HTTP 503 and the stable code already in the contract catalogue, `LLM_UNAVAILABLE` (the `model_unavailable` you mentioned), never a stack trace. U2 reuses this shape, and U4's central handler absorbs it with the rest of the catalogue.
- Everything else as designed: the gateway allow-list and the ArchUnit ban on model and HTTP clients outside the gateway, atomic storage with a row lock, separate timeouts, the bounded ingestion executor, HNSW, startup dimension and model checks, and text-free logging.

- Looks correct
- Request changes

[Answer]: Looks correct
