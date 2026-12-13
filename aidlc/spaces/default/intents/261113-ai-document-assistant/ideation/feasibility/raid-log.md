# RAID Log: AI Document Assistant

Upstream: `ideation/intent-capture/intent-statement.md`. Constraints: `constraint-register.md`. Owner of every item: the project owner (Intent Q5).

## Risks

| ID | Risk | Likelihood | Impact | Mitigation |
|---|---|---|---|---|
| R1 | A small local model answers beyond the retrieved text, or answers when the documents don't contain the answer. This breaks the first success metric | Medium | High | Relevance threshold on retrieval, so "not found" is decided before the model is called when nothing relevant is retrieved. A strict grounded prompt. Citations built from retrieval metadata, never from model text. An evaluation question set with expected document and page |
| R2 | p95 answer latency exceeds 15 seconds on the laptop (C-21) | Low–Medium | Medium | Cap answer length and retrieved-chunk count. Choose the model size to fit the GPU. Measure in Build and Test |
| R3 | Uploading an 800-page PDF takes minutes, so the request times out or holds resources | Medium | Medium | Decide in requirements or design: asynchronous ingestion with a status endpoint, or a documented upload size and time limit |
| R4 | Text extraction loses or misorders page text (columns, tables, headers), which weakens retrieval and citations | Medium | Medium | Extract per page so citations stay correct even when the text is imperfect. Test against sample PDFs |
| R5 | The container cannot reach LM Studio on the host (networking differs between Docker Desktop on Windows and Linux hosts) | Low | Medium | LM Studio base URL as configuration. Document the host-gateway setting for Linux in the README |
| R6 | Changing the embedding model changes the vector dimension or meaning, which invalidates the stored index | Low | Medium | Record the embedding model per stored chunk or in configuration. Document that a model change needs a re-index |
| R7 | The API key leaks, or the laptop's port is exposed beyond the intended network | Low | High | Key only from environment or secret configuration, never committed. Bind to localhost by default for the v1 laptop deployment |
| R8 | GPU VRAM is too small for both the chat and embedding models at once | Low | Medium | 4-bit quantised 7–8B chat model plus a small embedding model. Fall back to a smaller chat model |

## Assumptions

| ID | Assumption | Validate by |
|---|---|---|
| A1 | A 4-bit 7–8B open-weight chat model plus an embedding model fit together in the laptop GPU's VRAM | Loading both in LM Studio before Construction |
| A2 | That model meets 15 s p95 for typical questions with about 5 retrieved chunks | Latency measurement in Build and Test |
| A3 | The team's PDFs are text-based (not scanned images) | Spot-check sample documents |
| A4 | The upper bound of about 150,000 chunks performs adequately in pgvector on the laptop | Load test at the 50 × 800-page bound |
| A5 | LM Studio's OpenAI-compatible endpoints behave compatibly enough for Spring AI's OpenAI client | Smoke test early in Construction |

## Issues

| ID | Issue | Action |
|---|---|---|
| I1 | The project folder is not a git repository, so changes cannot be undone or traced | Run `git init` before Construction |
| I2 | No evaluation method for citation correctness or honest "not found" is defined yet (intent review finding R-03) | Define it in Requirements Analysis |

## Dependencies

| ID | Dependency | Type | Note |
|---|---|---|---|
| D1 | LM Studio running on the host with a chat model and an embedding model loaded, and its server enabled | External runtime | Not containerised (C-11) |
| D2 | Docker Desktop (Windows) or Docker Engine with Compose | Tooling | For the service and PostgreSQL |
| D3 | PostgreSQL with the pgvector extension | Open-source runtime | Runs as a container |
| D4 | Spring AI support for OpenAI-compatible endpoints and pgvector | Library | Open source (C-30) |
| D5 | Open-weight chat and embedding models whose licences permit internal use | Model licence | Accepted exception (C-30) |
