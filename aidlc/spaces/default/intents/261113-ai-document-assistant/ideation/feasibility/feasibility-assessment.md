# Feasibility Assessment: AI Document Assistant

Upstream: `ideation/intent-capture/intent-statement.md` (problem, customer, success metrics, v1 boundary). Answers: `feasibility-questions.md` (Q1–Q7).

## Verdict

**Feasible, with medium risk on answer quality and low risk elsewhere.** Every capability in the intent statement can be delivered with open-source components plus LM Studio and open-weight models (Q6). The work can run entirely on the reference laptop (Q1, Q7). The main uncertainty is not whether the system can be built. It is whether a small local model reliably cites correctly and declines honestly, which is the intent's first success metric.

## Technical Viability by Capability

| Capability (from intent statement) | Viability | Basis |
|---|---|---|
| Upload text-based PDFs via REST | High | Mature open-source PDF text extraction exists, and it reads text page by page, which is what page citations need. OCR is out of scope (intent v1 boundary) |
| Split, embed and store chunks persistently | High | LM Studio exposes an OpenAI-compatible embeddings endpoint (Q3). PostgreSQL with pgvector is open source and gives durable storage across restarts (Q4) |
| Answer questions with a local LLM | High | LM Studio exposes an OpenAI-compatible chat endpoint on the same host (Q2). Spring AI supports OpenAI-compatible endpoints with a configurable base URL |
| Citations: source document and page per supporting chunk | High (mechanics) / Medium (quality) | Document and page can be carried as chunk metadata and returned deterministically from retrieval results, without trusting the model to invent them. Whether the model's answer actually rests on the cited chunks is the quality risk (R1 in RAID) |
| Honest "not found" | Medium | Needs two guards: a retrieval relevance threshold and an explicit instruction to the model. Small open-weight models sometimes answer anyway (R1) |
| Docker setup | High, with one caveat | The service and PostgreSQL run in containers. LM Studio stays outside Docker on the host (Q2), so the container must reach the host's LM Studio port. Docker Desktop on Windows supports this. The base URL must be configurable for the later move to a shared host (Q7) |
| Simple API key protection | High | A single shared key checked on every request (intent: Target Customer) |

## Capacity and Latency Estimate

These estimates are conservative and unmeasured. They are **assumptions**, to be confirmed by measurement in Construction.

- **Model fit [assumption]:** an 8 GB VRAM GPU (Q1) fits a roughly 7–8B-parameter chat model at 4-bit quantisation (about 5 GB) plus a small embedding model (under 1 GB) at the same time.
- **Answer latency [assumption]:** retrieval and embedding of the question take well under a second. Generation with that model on an RTX 3080 laptop GPU is expected to stay within the 15-second p95 target (Q1) for answers of a few hundred tokens with about 5 retrieved chunks as context. The main levers if it doesn't are a smaller model, fewer or shorter chunks, and a capped answer length.
- **Library volume [assumption]:** the upper bound is about 50 PDFs × 800 pages (Q5), roughly 40,000 pages and on the order of 50,000–150,000 chunks. pgvector handles this comfortably on a laptop.
- **Ingestion time [assumption]:** embedding an 800-page PDF locally may take several minutes. A request that waits for the whole ingestion could exceed client or proxy timeouts (R3 in RAID).

## Risk Analysis Summary

| Area | Level | Note |
|---|---|---|
| Answer correctness and honest "not found" | Medium | Core success metric that depends on model behaviour. Mitigated by retrieval thresholds, strict prompting, deterministic citations, and an evaluation question set |
| Latency | Low–Medium | Plausible on the hardware, but unmeasured |
| Large-PDF ingestion | Medium | Long-running uploads. A design decision for later stages |
| Container-to-host networking | Low | Known pattern. Must be configuration, not code (Q7) |
| Single laptop deployment | Low (accepted) | No availability target for v1 (Q7) |
| Confidentiality | Low | Every processing step stays on the machine (Q3). A cloud fallback must never be configured |

Details, owners and mitigations are in `raid-log.md`. The binding limits are in `constraint-register.md`.

## Recommendation

Proceed to Scope Definition. Carry three items into requirements:

- Pin the evaluation method for citation correctness and honest "not found". This was finding R-03 on the intent; a curated question set with expected document and page is recommended.
- Decide synchronous or asynchronous ingestion for large PDFs.
- Treat confidentiality as a constraint, not a ranked metric (finding R-02 on the intent; see C-01).
