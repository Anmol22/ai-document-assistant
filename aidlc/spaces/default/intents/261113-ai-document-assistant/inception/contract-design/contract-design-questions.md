# Contract Design Questions

Inputs: `inception/units-generation/unit-of-work.md`, `unit-of-work-dependency.md`, `inception/domain-design/components.md`, `inception/requirements-analysis/requirements.md`.

## Boundaries to pin down

- **Public REST API**: used by team members, Swagger UI and the evaluation module (U5). This is the main external contract.
- **In-process boundaries between Units** inside the modular monolith: the KnowledgeIndex, ModelGateway, DocumentLibrary and Ingestion interfaces, plus the typed-error catalogue that U2 and U3 feed into U4's error handler.
- **Shared database schema** (`documents`, `chunks`), changed by U1 and U3.
- **LM Studio** (consumed): the OpenAI-compatible chat and embeddings endpoints.

## Q1. [Architect] How is the public API versioned?

Why it matters: the evaluation module and teammates' scripts depend on the API shape.

A. The version is in the path (`/api/v1/...`). Adding fields or endpoints is allowed within v1, and clients must ignore unknown fields. Removing or renaming anything requires `/api/v2` (recommended)
B. The version is in a header (`Accept-Version`)
C. No versioning in v1
D. Not yet decided
X. Other (please specify)

[Answer]: A. Version in the path (/api/v1/...), as recommended. Additive changes only within v1; removing or renaming means /api/v2.
**Mode:** chat

## Q2. [Architect] What shape do error responses take?

Why it matters: every error code (`LLM_UNAVAILABLE`, duplicate, too large, and so on) uses this one shape.

A. The standard Problem Details format (RFC 9457, `application/problem+json`), with an added stable `code` field and the `requestId`. Spring Boot supports it natively (recommended)
B. A custom `{ "code": ..., "message": ..., "requestId": ... }` body
C. Not yet decided
D. Not applicable
X. Other (please specify)

[Answer]: A. RFC 9457 Problem Details (application/problem+json) via Spring's ProblemDetail, with an added stable `code` field and requestId. Tests and the evaluation module assert on `code`, never the message. The `detail` field must never contain document text or question text.
**Mode:** chat

## Q3. [Architect] How strictly are the boundaries between components inside the service enforced?

Why it matters: the Units share one codebase, so a careless import can quietly couple them.

A. Each component package exposes a small public interface (for example `KnowledgeIndex`, `ModelGateway`) and keeps its implementation internal. ArchUnit tests fail the build when another package reaches into internals. U4 owns the error-code catalogue, and the other Units contribute typed exceptions to it (recommended)
B. Interfaces by convention only, with no automated check
C. Not yet decided
D. Not applicable
X. Other (please specify)

[Answer]: A. Each component package exposes a small public interface, internals package-private, ArchUnit fails the build on violations. The error-code catalogue lives in the Operations component (not U4, which folded into U3); U2 and U3 contribute typed exceptions that map to codes there.
**Mode:** chat

## Consolidated Summary Confirmation

Does this all look correct before I generate the artifact?

- Versioning: the path carries the version (`/api/v1/...`). Only additive changes are allowed within v1, and removing or renaming anything means `/api/v2`.
- Errors: RFC 9457 Problem Details (`application/problem+json`) via Spring's `ProblemDetail`, with a stable `code` field and the `requestId`. Tests and the evaluation module assert on `code`, never on the message. `detail` never contains document text or question text.
- Internal boundaries: each component package exposes a small public interface, with internals package-private. ArchUnit fails the build on violations.
- Error catalogue: it lives in the Operations component, and U2 and U3 contribute typed exceptions that map to codes there. Note on numbering: after the merge, Operations is built in `u4-access-operations` (the renumbered U4). The unit folded into U3 was the old library-management unit. So the catalogue lands in the Operations component, in u4-access-operations, as you intended.

- Looks correct
- Request changes

[Answer]: Looks correct
