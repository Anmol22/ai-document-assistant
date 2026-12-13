# Constraint Register: AI Document Assistant

Upstream: `ideation/intent-capture/intent-statement.md`. Answers: `feasibility-questions.md`.

## Regulatory and Confidentiality

| ID | Constraint | Type | Source |
|---|---|---|---|
| C-01 | No document text, chunk, embedding input or question leaves the host. The LLM and the embedding model both run locally in LM Studio. No third-party AI API may be configured, even as a fallback | Hard | Intent Q2; Feasibility Q3 |
| C-02 | No formal regulatory regime applies (no GDPR, HIPAA or SOC 2 obligations identified); only internal confidentiality | Context | Feasibility Q3 |
| C-03 | Access to the API is protected by a simple shared API key | Hard | Intent Q1 |

## Technical

| ID | Constraint | Type | Source |
|---|---|---|---|
| C-10 | Java 21, Spring Boot 4.1.x, Spring AI 2.0.x (the brief said Java 17; changed by the owner on 2026-11-15, see ADR-009 in `construction/u1-skeleton/infrastructure-design/infrastructure-specification.md`) | Hard | Initial description; owner decision (infrastructure design Q2) |
| C-11 | LLM served by LM Studio through its OpenAI-compatible API, running on the same host outside Docker | Hard | Initial description; Feasibility Q2 |
| C-12 | Embeddings produced by an embedding model served by LM Studio | Hard | Feasibility Q3 |
| C-13 | Documents and their index persist across restarts and redeploys, using PostgreSQL with pgvector | Hard | Feasibility Q4 |
| C-14 | Text-based PDFs only. No OCR, no other formats | Hard (v1) | Intent Q7 |
| C-15 | REST API only. No web UI, no conversation memory, no streaming responses | Hard (v1) | Intent Q7 |
| C-16 | The service is packaged as Docker containers, and every host-specific setting (LM Studio URL, database, API key, model names) is external configuration, so it can move to a shared host without code changes | Hard | Feasibility Q7 |
| C-17 | Answers return citations with the source document and page for each supporting chunk | Hard | Initial description |

## Capacity and Performance

| ID | Constraint | Type | Source |
|---|---|---|---|
| C-20 | Reference hardware: a Windows laptop with an RTX 3080 laptop GPU (8+ GB VRAM). A later shared host has similar or better hardware | Hard | Feasibility Q1, Q7 |
| C-21 | 95% of answers within 15 seconds end to end on the reference laptop. The owner will tighten this after measurement | Target | Feasibility Q1 |
| C-22 | Library: up to about 50 PDFs, from a few pages up to about 800 pages each | Design limit | Feasibility Q5 |

## Organizational and Commercial

| ID | Constraint | Type | Source |
|---|---|---|---|
| C-30 | Zero budget. Open-source components only, with LM Studio and open-weight models as the accepted exceptions | Hard | Feasibility Q6 |
| C-31 | No fixed deadline | Context | Feasibility Q6 |
| C-32 | A single owner decides scope and priority | Context | Intent Q5 |
| C-33 | v1 runs only on the owner's laptop; no availability target | Context | Feasibility Q7 |
| C-34 | Deliverables include unit tests, a README with architecture decisions, and a Docker setup | Hard | Initial description |
