# ADR 0005: One chat call at a time, and 429 LLM_BUSY when the queue wait runs out

**Status:** Accepted (owner, u2 NFR design Q1).

## Context

- LM Studio generates one answer at a time on the laptop's single GPU. Several questions sent at once do not
  run faster in parallel; they slow each other down, and each may then hit the 30 s chat timeout.
- A caller needs to tell "the model is healthy but busy, retry shortly" from "the model is down".

## Decision

- The model gateway holds a fair semaphore with one permit around the chat call. A question that reaches
  the chat step waits for the permit up to `MODEL_CHAT_QUEUE_WAIT` (default 20 s); waiting questions are
  served in arrival order.
- The chat read timeout (30 s) starts only once the permit is held. The permit is released on every path,
  a timeout included.
- A question that does not get the permit in time, or is interrupted while waiting, fails with
  `ModelBusyException`: `429 LLM_BUSY` with `Retry-After: 5`. No chat call is made.
- Model failures (down, timeouts, error responses) stay `503 LLM_UNAVAILABLE`.
- Embedding calls are not gated: question embeddings are short, and ingestion embeddings are already
  limited by ingestion concurrency.

| Code | Meaning | Client action |
|---|---|---|
| `429 LLM_BUSY` | The model is healthy but busy; the queue wait ran out | Back off and retry |
| `503 LLM_UNAVAILABLE` | The model is down, failing or timing out | Try again later; check the health endpoint |

## Consequences

- *Positive:* concurrent questions queue instead of overloading the GPU; a single user never waits (the
  queue is empty). The `429` is an additive change to the C2 error catalogue and the C1 contract of
  `POST /api/v1/questions`.
- *Negative:* the bulkhead is in-process. A second service instance would need a shared limit, which is
  documented for the move to a shared host.
- *Observability:* a run of `429` lines in the log (`question.failed step=chat_queue kind=busy`) is the
  signal that concurrency, not the code, is the bottleneck.
- *Security:* no change. The queue lives inside the gateway package, so the outbound-client rules (ArchUnit,
  host allow-list) cover it unchanged.

## Alternatives rejected

- *No limit:* parallel chats on one GPU slow every question and turn load into `503` timeouts.
- *Answer `503` when busy:* tells the client the model is down when it is only busy, so clients cannot
  choose the right retry behaviour.
- *An unbounded queue:* a burst of questions would wait far beyond any useful response time.
