# Delivery Planning Questions

Inputs: `inception/units-generation/unit-of-work.md`, `unit-of-work-dependency.md`, `unit-of-work-story-map.md`, `inception/contract-design/contract-summary.md`, `inception/requirements-analysis/requirements.md`, `inception/user-stories/stories.md`, `inception/domain-design/components.md`, `inception/practices-discovery/team-practices.md`.

Already settled by earlier answers, so not asked again:
- Build order: risk-first, starting with a thin end-to-end slice (scope Q5, team practice).
- Building: strictly one Unit at a time (units Q3).
- Who builds: the AI developer for every Bolt, reviewed by you.
- Top worry: answer correctness from a small local model (feasibility risk R1).

A **Bolt** is one build pass over a piece of the work that ends in something that runs and is checked.

## Q1. [Delivery lead] After the skeleton (U1), in what order should the remaining Units be built?

Why it matters: the dependency graph allows several orders. The order decides how early answer quality gets measured.

A. U2 grounded answering → U5 evaluation → U3 ingestion lifecycle → U4 access and operations → U6 release and docs. This measures answer quality and latency against the real targets as early as possible, which is the riskiest part (recommended)
B. U2 → U3 → U4 → U5 → U6, so the service is feature-complete before evaluation
C. U3 → U2 → U4 → U5 → U6, so robust uploads come first
D. No preference
X. Other (please specify)

[Answer]: X. Order: U3 (ingestion lifecycle) → U2 (grounded answering) → U5 (access/operations) → U6 (evaluation), then U7 release docs. Ingestion before answering, so the answering unit tests citations and the threshold against real stored chunks, not faked data. (Mapped to the current unit numbering: u1-skeleton → u3-ingestion-lifecycle → u2-grounded-answering → u4-access-operations → u5-evaluation → u6-release-docs.)
**Mode:** chat

## Q2. [Delivery lead] How big is one Bolt?

A. One Unit per Bolt, giving 6 Bolts, each ending in a checked, runnable increment (recommended)
B. Bundle related Units, for example U3 with U4 as one Bolt
C. Not yet decided
D. Not applicable
X. Other (please specify)

[Answer]: A. One unit per Bolt, as recommended.
**Mode:** chat

## Q3. [Platform engineer] Which models will you load in LM Studio for the skeleton?

Why it matters: this is the one external dependency. The embedding model fixes the vector column size in the first database migration (contract open question C4), and the chat model drives the 15-second latency target.

A. Qwen2.5-7B-Instruct (4-bit) for chat, and nomic-embed-text-v1.5 (768 dimensions) for embeddings
B. Llama 3.1 8B Instruct (4-bit) for chat, and bge-m3 (1024 dimensions) for embeddings
C. Not chosen yet: make the dimension configurable and pick when the skeleton is built
D. Not applicable
X. Other (please specify)

[Answer]: C, leaning A. Decide at the skeleton (U1), leaning Qwen2.5-7B-Instruct + nomic-embed-text (768). The embedding dimension is fixed in the pgvector column, so pin it at U1; 768 is lighter on VRAM and storage than bge-m3's 1024 and enough for English v1. Confirm both load in LM Studio during U1 before committing. One thing to flag now rather than later: when you pin the embedding model at U1, write the model name and dimension into your .env.example and a short ADR. If LM Studio silently loads a different embedding model one day, your new vectors won't match the old ones, and that's a horrible bug to track down.
**Mode:** chat

## Consolidated Summary Confirmation

Does this all look correct before I generate the artifact?

- Bolt order, one Unit per Bolt (6 Bolts): B1 u1-skeleton → B2 u3-ingestion-lifecycle → B3 u2-grounded-answering → B4 u4-access-operations → B5 u5-evaluation → B6 u6-release-docs. Your message used the earlier numbering; this is the same order in the current unit names. Ingestion comes before answering, so answering is tested against real stored chunks, not faked data. The order respects the dependency graph.
- Models: pinned during U1 after confirming both load in LM Studio, leaning Qwen2.5-7B-Instruct (4-bit) for chat and nomic-embed-text-v1.5 (768 dimensions) for embeddings.
- U1 also writes the pinned embedding model name and dimension into `.env.example` and a short ADR.
- My addition to guard against a silent model swap: at startup, the service compares the configured embedding model name with the `embedding_model` recorded on stored chunks. On a mismatch it refuses to start, pointing to the re-embedding note. The dimension check alone can't catch a different model of the same size.
- Unchanged from before: risk-first, one Unit at a time, built by the AI developer with your review at each checkpoint. The only external dependency is LM Studio with the chosen models loaded.

- Looks correct
- Request changes

[Answer]: Looks correct
