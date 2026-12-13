# Risk and Sequencing Rationale

A **Bolt** is one build pass over a piece of the work that ends in something running and checked. The **walking skeleton** is a minimal version that runs end to end, built first to prove the pieces connect.

Inputs: `bolt-plan.md`; `inception/units-generation/unit-of-work-dependency.md`; feasibility risks in `ideation/feasibility/raid-log.md`; `inception/requirements-analysis/requirements.md`; answers in `delivery-planning-questions.md`.

## Heuristic

**Risk-first, with the walking skeleton first** (Cockburn's walking skeleton; Cohn's risk-first ordering). The owner chose risk-first at scope definition and confirmed the skeleton at practices discovery. No formal scoring model such as WSJF is used: with one builder, one mob and no deadline, cost of delay is flat, so the order follows risk reduction and dependencies.

## Why This Order

| Position | Bolt | Risk it retires | Why here |
|---|---|---|---|
| 1 | B1 skeleton | R5 container-to-host networking; R6 / A5 embedding dimension and LM Studio compatibility; A1 model fit in VRAM; first look at R1 answer quality and R2 latency | The integration points break first (owner's practice). It is the only root of the dependency graph |
| 2 | B2 ingestion lifecycle | R3 large-PDF ingestion; R4 extraction quality; the ADR-002 invariant (no partial chunks) | The owner's choice (Q1): answering must be tested on **real stored chunks**, so the storage lifecycle has to be trustworthy first |
| 3 | B3 grounded answering | R1 answer correctness and honest declines, the top product risk | It builds on B2's real data. It must come before the evaluation, which measures it |
| 4 | B4 access and operations | R7 key leak or exposure; log safety | It is low risk: Spring-standard patterns. The skeleton has a placeholder key check until then |
| 5 | B5 evaluation | Proves NFR1, NFR3 and NFR4 on the reference hardware | It needs B3. Running it before release leaves time to tune |
| 6 | B6 release and docs | Operational repeatability; knowledge transfer | It documents the final state, so it depends on everything else |

## Deviations From the Dependency Graph

None. Every Bolt starts only after the Units it depends on. Choosing U3 before U2 is a free choice between independent Units (both depend only on U1). It is justified above by the owner's real-data rationale.

## Trade-offs Accepted

- Evaluation (B5) comes fourth rather than right after answering, so quality is first measured end to end after B4. B3's own tests and logged scores give earlier signals.
- The model pin happens inside B1, not before it. The owner confirms both models load before committing the 768-dimension migration. Changing the embedding model later means re-embedding every document, and the startup check (model name against stored chunks) catches a silent swap.
