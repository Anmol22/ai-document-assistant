# Intent Backlog: AI Document Assistant (v1)

Derived from `scope-document.md`, `ideation/intent-capture/intent-statement.md`, `ideation/feasibility/feasibility-assessment.md` and `ideation/feasibility/constraint-register.md`.

## Prioritization Method

**MoSCoW** sets what is in v1. **Risk-first ordering** (scope Q5) sequences it; this is WSJF with risk reduction weighted highest. Every confirmed item is a Must: the owner pinned v1 tightly, and the explicit Won't list in `scope-document.md` holds the boundary. There are no Should or Could items, because none was asked for.

## Backlog (in build order)

| ID | Proto-Unit | MoSCoW | Order rationale | Depends on | Traces to |
|---|---|---|---|---|---|
| IB-01 | **End-to-end walking slice**: upload one PDF, extract text per page, chunk, embed through LM Studio, store in pgvector, ask a question, get an answer with document-and-page citations | Must | Risk-first. Proves R1, R2, R5 and A5 before anything else is built on them | None | Initial description; C-11 to C-13, C-17 |
| IB-02 | **Grounded answering and honest "not found"**: relevance threshold, strict grounded prompt, citations taken from retrieval metadata, a decline response when nothing relevant is found | Must | The first success metric and the top risk R1 | IB-01 | Intent Q3; R1 |
| IB-03 | **Asynchronous ingestion lifecycle**: immediate document ID, status `pending`, `processing`, `ready` or `failed`, restart recovery marks interrupted documents `failed` | Must | Large-PDF risk R3. Changes the upload contract, so it comes early | IB-01 | Scope Q2; R3 |
| IB-04 | **Document management**: list (status, page count), delete with all chunks, duplicate rejection by content hash | Must | Needed to curate a shared library | IB-03 | Scope Q1 |
| IB-05 | **API key protection** on every endpoint except health; key from configuration, never committed | Must | Small and cross-cutting. Lands before the service is exposed | IB-01 | Intent Q1; C-03; R7 |
| IB-06 | **Operational basics**: health endpoint (database and LM Studio), privacy-safe logging (request IDs, timings, chunk IDs only), clear error responses for LM Studio unavailable and PDFs with no text | Must | Hardening after the core path works | IB-01 | Scope Q4; C-01 |
| IB-07 | **Evaluation set and automated check**: about 20 answerable questions with expected document and page, about 5 unanswerable ones, run against public sample PDFs, also measuring p95 latency | Must | Verifies the success metrics. Needs grounded answering in place | IB-02 | Scope Q3; C-21; intent review finding R-03 |
| IB-08 | **Docker packaging and external configuration**: Compose with the service and PostgreSQL+pgvector; LM Studio reached on the host; every host-specific setting in configuration | Must | A minimal version is needed for IB-01; completed here | IB-01 | C-16; R5 |
| IB-09 | **README with architecture decisions** | Must | Written last, so it records the decisions as built | All | Initial description; C-34 |
| — | **Unit tests** (cross-cutting): written with each item; the mvp plan's 80% line-coverage floor applies | Must | Part of every item, not a separate step | — | Initial description; org Testing Posture |

## Value Stream Map

```mermaid
flowchart LR
    U[Team member uploads PDF] --> S[Document ID returned<br/>status pending]
    S --> E[Extract text per page]
    E --> C[Chunk with document and page]
    C --> V[Embed locally<br/>LM Studio]
    V --> P[Store in pgvector<br/>status ready]
    Q[Team member asks a question] --> R[Embed question and retrieve top chunks]
    P --> R
    R --> T{Relevant enough?}
    T -- no --> N[Honest not-found response]
    T -- yes --> G[Local LLM answers from the chunks]
    G --> A[Answer plus citations:<br/>document and page]
```

Text fallback: an upload returns a document ID immediately. In the background the PDF is extracted page by page, chunked with document and page metadata, embedded locally, and stored, which marks it ready. A question is embedded and matched against stored chunks. If nothing is relevant enough, the response says the documents don't contain the answer. Otherwise the local LLM answers from the retrieved chunks, and the response cites the document and page of each supporting chunk.

The customer outcome is time saved finding answers, with confidential documents never leaving the machine (intent statement: Problem Statement).

## Assumptions & Open Questions

- [assumption] The evaluation set runs over a few public sample PDFs committed with the project (see `scope-document.md`).
