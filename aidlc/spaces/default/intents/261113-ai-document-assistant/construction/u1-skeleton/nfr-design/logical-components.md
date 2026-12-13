# Logical Components: u1-skeleton

Bridges the NFR designs (`security-design.md`, `performance-design.md`, `scalability-design.md`, `reliability-design.md`, `observability-design.md`) with the components in `inception/domain-design/components.md`, the interfaces in `inception/contract-design/contract-summary.md` (C3), and the workflows in `construction/u1-skeleton/functional-design/functional-spec.md`.

| Package | Logical components in u1 | NFR patterns applied | Failure domain |
|---|---|---|---|
| `gateway` | `ModelGatewayProperties`, `ModelEndpointGuard`, `ModelGateway` (chat and embedding clients, timeouts, retry on connection errors) | Allow-list (NFR2.1, NFR2.2), timeouts (NFR12.1, NFR12.2), retry policy (NFR12.4) | LM Studio |
| `index` | `KnowledgeIndex` (JDBC repository: storeAll, removeAll, search) | HNSW (NFR6.2), joins the caller's transaction (NFR5.2) | PostgreSQL |
| `ingestion` | `PdfPageExtractor`, `PageChunker`, `Ingestion` (stateless pipeline) | Batched embeddings (NFR6.3) | LM Studio (embeddings), PDF parsing |
| `documents` | `DocumentLibrary`, `DocumentRepository`, `DocumentController`, `ingestionExecutor` | Bounded executor (NFR6.1), atomic completion (NFR5.2) | PostgreSQL |
| `answering` | `QuestionAnswering`, `PromptBuilder`, `CitationAssembler`, `QuestionController` | Call count (NFR1.2), prompt bound (NFR1.3), timing log (NFR1.1) | LM Studio (chat), PostgreSQL |
| `security` | `ApiKeyFilter`, `ApiKeyProperties` | Constant-time key check (NFR7.1) | none |
| `startup` | `StartupChecks` | Dimension probe and model check (NFR12.5) | LM Studio, PostgreSQL |
| (test) | ArchUnit `ArchitectureTest` | Gateway-only model and HTTP clients; package internals private (NFR2.3) | build |

**Blast radius:** LM Studio down stops startup and fails new ingestions and questions, but no data is lost. Database down stops everything; the data is safe on the volume.

**Shared resources:** one PostgreSQL database (tables `documents`, `chunks`) and one LM Studio instance on the host.
