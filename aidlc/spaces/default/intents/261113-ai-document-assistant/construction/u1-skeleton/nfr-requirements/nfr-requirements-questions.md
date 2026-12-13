# NFR Requirements Questions: u1-skeleton

Inputs: `construction/u1-skeleton/functional-design/functional-spec.md` and `rules.md`, `inception/requirements-analysis/requirements.md` (NFR1–NFR12), `inception/contract-design/contract-summary.md`.

Most targets are already quantified upstream: p95 ≤ 15 s, the 80% coverage floor, confidentiality, durability and the capacity bound. Two choices are still open.

## Q1. [Architect] Which framework line should the skeleton pin?

Why it matters: Spring AI versions are tied to Spring Boot versions, and every later Unit builds on this choice. Both options run on Java 17.

A. Spring Boot 3.5.x with Spring AI 1.x (the latest 1.x release that supports Boot 3.5): a mature, well-documented pairing. Exact patch versions are confirmed against Maven Central when the code is generated (recommended)
B. Spring Boot 4.x with Spring AI 2.x: newer, but less community material for this exact pairing
C. Not yet decided
D. Not applicable
X. Other (please specify)

[Answer]: B, pinned to Spring Boot 4.1.x with Spring AI 2.0.x. The owner's reasons: Spring Boot 3.5.x reached open-source end-of-life on June 30, 2026, and a new portfolio project should not start on an EOL base; Spring AI 2.x targets Boot 4.x while Spring AI 1.1.x targets Boot 3.5.x, so the two choices are locked together; Boot 4.0's OSS window closes December 31, 2026, so pin 4.1.x, which runs to July 2027. Caveat accepted: Spring AI 2.0's docs and community answers are thinner than 1.x. Record the deliberate choice of the current line in an ADR.
**Mode:** chat

## Q2. [Architect] What default timeouts should the model calls use?

Why it matters: chat and embeddings have separate timeouts (ADR-003), and a timeout is never retried. The chat timeout must leave room inside the 15-second p95 answer budget.

A. Chat 30 s, embeddings 60 s per batch, with a connect timeout of 5 s for both. All configurable. Answers slower than the p95 target still complete, and the evaluation (U5) reports them (recommended)
B. Chat 15 s (a hard cap at the p95 target), embeddings 60 s, connect 5 s
C. Not yet decided
D. Not applicable
X. Other (please specify)

[Answer]: A. Separate timeouts as recommended: chat 30 s, embeddings 60 s per batch, connect 5 s, all configurable. A hard 15 s chat cap would conflate two things: the p95 ≤ 15 s is a target you measure against, not a limit you enforce mid-request. Hard-capping would kill a correct-but-slow answer and lose the data point showing how slow it was. Let it complete and let the evaluation record it against the p95.
**Mode:** chat

## Consolidated Summary Confirmation

Does this all look correct before I generate the artifact?

- Framework: Spring Boot 4.1.x with Spring AI 2.0.x on Java 17. Exact patch versions are confirmed against Maven Central at code generation.
- An ADR records the deliberate choice of the current line: 3.5.x is past its open-source end-of-life, 4.0.x support ends December 31, 2026, and 4.1.x runs to July 2027. It also records the accepted risk that Spring AI 2.0 has thinner docs.
- Timeouts: chat 30 s, embeddings 60 s per batch, connect 5 s, all configurable. Timeouts are never retried.
- The 15 s p95 is a measured target, not an enforced cap. Slow answers complete, and the evaluation records them.
- Everything else carries over from earlier stages: p95 ≤ 15 s, the 80% coverage floor, confidentiality via the gateway and allow-list, durability, and the 50-PDF × 800-page capacity bound.

- Looks correct
- Request changes

[Answer]: Looks correct
