# Unit Dependencies

Units: `unit-of-work.md`. Components: `inception/domain-design/components.md`. This file describes topology only. The build order is chosen in Delivery Planning.

## Dependency Graph

```yaml
units:
  - name: u1-skeleton
    kind: service
    depends_on: []
  - name: u2-grounded-answering
    kind: service
    depends_on: [u1-skeleton]
  - name: u3-ingestion-lifecycle
    kind: service
    depends_on: [u1-skeleton]
  - name: u4-access-operations
    kind: service
    depends_on: [u1-skeleton]
  - name: u5-evaluation
    kind: library
    depends_on: [u2-grounded-answering]
  - name: u6-release-docs
    kind: packaging
    depends_on: [u2-grounded-answering, u3-ingestion-lifecycle, u4-access-operations, u5-evaluation]
```

```mermaid
graph TD
    U1[u1-skeleton] --> U2[u2-grounded-answering]
    U1 --> U3[u3-ingestion-lifecycle]
    U1 --> U4[u4-access-operations]
    U2 --> U5[u5-evaluation]
    U2 --> U6[u6-release-docs]
    U3 --> U6
    U4 --> U6
    U5 --> U6
```

Text fallback: U2, U3 and U4 each depend on U1. U5 depends on U2. U6 depends on U2, U3, U4 and U5. The graph has no cycles. (An arrow points from a Unit to the Units that depend on it.)

## Why Each Edge Exists

| Dependent | Depends on | Reason |
|---|---|---|
| u2-grounded-answering | u1-skeleton | Extends QuestionAnswering, KnowledgeIndex search and ModelGateway, which U1 creates |
| u3-ingestion-lifecycle | u1-skeleton | Extends DocumentLibrary, Ingestion, the schema and the atomic ready transaction from U1 |
| u4-access-operations | u1-skeleton | Wraps the running service (filter, health, error handler) and replaces U1's placeholder key check |
| u5-evaluation | u2-grounded-answering | Its pass/fail criteria (declines, citation correctness) only hold once threshold, not-found and citation validation exist |
| u6-release-docs | u2, u3, u4, u5 | The release script drives the full smoke path and the evaluation command, `.env.example` lists every setting introduced by all Units, and the README documents the final ADRs |

## Integration Points

| Between | Integration | Notes |
|---|---|---|
| All service Units | Shared codebase and in-process calls | One modular monolith. Package boundaries follow the components, and ArchUnit enforces the ModelGateway boundary |
| U1, U3 | Shared schema (`documents`, `chunks`) | Forward-only migrations. U3 adds the content-hash uniqueness and failure-reason columns via new migrations |
| U2 → U4 | Typed exceptions → central error handler | U2 defines error types, and U4 maps them to JSON codes (`LLM_UNAVAILABLE` and so on) |
| U5 → service | REST API (`/api/v1/documents`, `/api/v1/questions`) with `X-API-Key` | A real client. No in-process access |
| U6 → all | Scripts and docs | Release script, smoke script, `.env.example`, README |

## Parallel Development Opportunities (topology only)

- Once U1 exists, **U2, U3 and U4 have no edges between them**. Topologically they could be built in any order or side by side. Each one's code and tests pass with only U1 and its own code.
- U5 needs U2. U6 needs everything else.
- By the owner's choice, Construction builds **one Unit at a time**, because U2 to U4 touch shared core classes (DocumentLibrary, ModelGateway, configuration), and parallel copies would conflict on merge. That is an execution choice, not a dependency, so it is not encoded as edges.

## Walking Skeleton

**u1-skeleton** is the first Unit in every valid order (it is the only Unit with no dependencies). It runs on its own: upload one PDF, process it through live LM Studio into pgvector, and get one cited answer. It is verified by the team's Construction Verification Command (Compose up plus the smoke script) before any later Unit starts.
