# Reliability Design: u2-grounded-answering

Sources: `construction/u2-grounded-answering/nfr-requirements/reliability-requirements.md` and `performance-requirements.md`, `construction/u2-grounded-answering/functional-design/rules.md` (BR8.4, BR9.1–BR9.3), `inception/contract-design/contract-summary.md` (C2, C5), and `nfr-design-questions.md` (Q1).

## 1. Failure mapping (NFR12.7, NFR12.8)

The gateway's existing policy (u1 ADR-008) applies unchanged and is pinned here:

| Call | Connect | Read | Retries | Backoff |
|---|---|---|---|---|
| Question embedding (`embedQuery`) | 5 s | 10 s | 2, connection errors only | 200 ms, then 400 ms |
| Chat | 5 s | 30 s | 2, connection errors only | 200 ms, then 400 ms |

Timeouts, HTTP error statuses and malformed bodies are never retried.

**Worst case before `503`:**

| LM Studio state | Embedding stage | Chat stage | Total |
|---|---|---|---|
| Down: connection refused at once | 3 attempts + 0.6 s backoff | — | about 1 s |
| Host unreachable: connect hangs | 3 × 5 s + 0.6 s | — | about 16 s |
| Up but stalled | 10 s | 30 s | about 41 s (Q1 of NFR requirements) |

Every failure becomes `ModelUnavailableException(kind)`, and QuestionAnswering maps it to `503 LLM_UNAVAILABLE` (BR9.1). Failure kinds: `TIMEOUT`, `CONNECTION`, `HTTP_STATUS`, `MALFORMED`. No partial answer is ever returned.

## 2. Chat bulkhead (Q1: one chat at a time, `429 LLM_BUSY`)

LM Studio generates one answer at a time on one GPU. The gateway therefore holds a **fair semaphore with one permit** around the chat call:

1. A question that reaches the chat step calls `tryAcquire(chatQueueWait)`, where `chatQueueWait` defaults to 20 s (`MODEL_CHAT_QUEUE_WAIT`). The semaphore is fair, so waiting questions are served in arrival order.
2. **Acquired:** the chat call runs with its own 30 s read timeout, which starts only now. The permit is released in a `finally` block on every path.
3. **Not acquired in time:** the gateway throws `ModelBusyException`, which maps to `429 LLM_BUSY` with `Retry-After: 5`. No chat call is made.
4. **Interrupted while waiting:** the interrupt flag is restored and the question is treated as busy (`429`).

| Code | Meaning | Client action |
|---|---|---|
| `429 LLM_BUSY` | The model is healthy but occupied; the queue wait was exceeded | Back off and retry |
| `503 LLM_UNAVAILABLE` | The model is down, failing or timing out | Try again later; check the health endpoint |

**Scope of the bulkhead.**
- Embeddings are not gated. Question embeddings are short and fast, and ingestion embeddings are already limited by ingestion concurrency (u1 default 1).
- Ingestion and questions still share the GPU, so a large ingestion batch can slow a chat call. The 30 s timeout bounds that.
- The bulkhead is in-process only, because v1 is a single instance.

**Tests:**
- Two concurrent questions against a slow fake server: the second waits, then succeeds.
- With a 100 ms wait configured, a third question gets `ModelBusyException`.
- The permit is released after a chat timeout.
- Fairness: arrival order is preserved.

## 3. Degraded replies (NFR12.10)

`ModelGateway.chat` returns `ChatReply(text, finishReason)`. ReplyInterpreter treats each case below as not-found, never as an answer:

| Case | Not-found reason logged |
|---|---|
| Empty or whitespace-only text | `blank_reply` |
| Text blank once label markers are removed | `blank_reply` |
| `finishReason = length` (cut off by the token limit) | `truncated` |
| Missing `finishReason` | treated as complete; the reply is still validated by the label rules |

## 4. No-model paths while LM Studio is down (NFR12.9)

Validation, the unknown-ID check and scope resolution (WF-A steps A1–A5) only use PostgreSQL. A test with a gateway that throws on every call asserts that each of these outcomes still answers correctly:

- `400` for a blank question;
- `400 UNKNOWN_DOCUMENT_IDS`;
- the no-searchable-documents response;
- `503` for a question that needs embedding.

## 5. Consistency (NFR5.4)

The scope (ready document IDs) and the search run in separate statements, with no transaction spanning them. A document that stops being `ready` in between has no chunks left (u1 BR3.1: chunks exist only for ready documents, and deleting removes them in the same transaction), so the search cannot return a chunk from it. A document that becomes `ready` in between is simply not in this question's scope. Both are correct outcomes for a question already in flight.

## 6. Database failure

A database error during scope or search propagates as an unexpected exception. The central handler maps it to `500 INTERNAL_ERROR` (u1 handler now, U4's catalogue later). u2 adds no retry.
