# NFR Requirements Questions: u2-grounded-answering

Inputs: `construction/u2-grounded-answering/functional-design/functional-spec.md` and `rules.md`, `inception/requirements-analysis/requirements.md` (NFR1–NFR12), `inception/contract-design/contract-summary.md` (C5 LM Studio timeouts), and the u1 timeout decision (chat 30 s, embeddings 60 s, connect 5 s; connection errors retried twice at 200/400 ms; timeouts not retried).

The other targets carry over from u1 and the inception NFRs. One gap matters for this Unit.

## Q1. [Architect] How long may a question wait before it gets `503 LLM_UNAVAILABLE`?

Why it matters: a question makes two model calls, embedding the question and then the chat answer (FR6.4, NFR12, AC1.8.2 "503 within about that timeout"). The 60 s embedding timeout was sized for ingestion batches of many chunks; one question is a single short text. With today's timeouts, a stuck LM Studio could hold a question for about 60 s + 30 s.

A. Give the question embedding its own short timeout of 10 s (configurable), keep chat at 30 s. Worst case is then about 10 s + 30 s plus under 1 s of connection retries, about 41 s, and in practice a down LM Studio fails within about 5 s on connect (recommended)
B. Keep the 60 s embedding timeout for questions too (worst case about 91 s)
C. Add one overall question deadline (for example 35 s) that cancels whichever call is running
X. Other (please specify)

[Answer]: A. Question embedding gets its own 10 s timeout (configurable); chat stays 30 s; worst case about 41 s.
**Mode:** chat
