# Domain Design Questions

Inputs: `inception/requirements-analysis/requirements.md`, `inception/user-stories/stories.md`, `inception/practices-discovery/team-practices.md`.

## Proposed building blocks

These are the pieces of code to write. Infrastructure is not listed here: PostgreSQL/pgvector and LM Studio are dependencies.

- **DocumentLibrary**: upload validation, duplicate detection, the document lifecycle (pending, processing, ready, failed), list, get and delete, and restart recovery
- **Ingestion**: page-by-page text extraction, page-bound chunking, and handing chunks to be embedded and stored
- **KnowledgeIndex**: stores chunks with their embeddings, and runs the filtered similarity search
- **QuestionAnswering**: question validation, the relevance threshold, the grounded prompt, the model call, and citation building and validation
- **ModelGateway**: the only code that talks to LM Studio (chat and embeddings), with timeouts, retries, the host allow-list and the dimension check
- **AccessControl**: the API key check and its exemptions (health, docs)
- **Operations**: request IDs, health checks, privacy-safe logging, and the central error responses
- **EvaluationRunner**: runs the evaluation set against a running service

Three boundary choices have more than one sensible answer.

## Q1. [Architect] Who owns the stored chunks and their vectors?

Why it matters: ingestion writes chunks, question answering searches them, and delete removes them. Exactly one block should own them.

A. A separate KnowledgeIndex block owns chunks and vector search. Ingestion writes through it, QuestionAnswering searches through it, and DocumentLibrary asks it to remove a document's chunks. This keeps the pgvector specifics (iterative scans, dimension) in one place (recommended)
B. Ingestion owns chunks and exposes search to QuestionAnswering. One fewer block, but ingestion and search change for different reasons
C. QuestionAnswering owns chunks, and Ingestion writes into it
D. Not yet decided
X. Other (please specify)

[Answer]: A. A separate KnowledgeIndex, as recommended. Search must only return chunks from documents that are ready, a failed ingestion must leave no partial chunks, and deleting a document removes its chunks in the same transaction.
**Mode:** chat

## Q2. [Architect] Should all LM Studio calls go through one gateway block?

Why it matters: the confidentiality rule (only allow-listed hosts, never OpenAI's cloud) and the timeout, retry and dimension checks are easiest to prove when exactly one place makes outbound model calls.

A. Yes: one ModelGateway for both chat and embeddings, with the allow-list check, timeouts, retries and the embedding-dimension check in it (recommended)
B. Two gateways, one for embeddings (used by ingestion and search) and one for chat (used by answering), sharing the allow-list check
C. No gateway: each block calls its model client directly
D. Not yet decided
X. Other (please specify)

[Answer]: A. One ModelGateway, as recommended. Add an ArchUnit test so no other block can use the Spring AI model clients directly. Use separate timeouts for chat and embeddings, and retry only on connection errors, not on slow answers.
**Mode:** chat

## Q3. [Quality engineer] Where does the evaluation runner live?

Why it matters: the evaluation set runs against live LM Studio and must stay out of `mvnw verify`.

A. A separate client module or command in the same repository that calls the running service's REST API like a real user, so it measures true end-to-end latency (recommended)
B. An admin endpoint inside the service that runs the set internally
C. A JUnit test class tagged to run only on demand
D. Not yet decided
X. Other (please specify)

[Answer]: A. A separate client module, as recommended. Keep it out of the default mvnw verify build, since it needs the running stack and LM Studio. It reads the API key from the environment and runs on demand.
**Mode:** chat

## Consolidated Summary Confirmation

Does this all look correct before I generate the artifact?

- Eight building blocks: DocumentLibrary, Ingestion, KnowledgeIndex, QuestionAnswering, ModelGateway, AccessControl, Operations, EvaluationRunner.
- KnowledgeIndex alone owns chunks and vector search. Search returns only chunks of `ready` documents. A failed ingestion leaves no partial chunks: all of a document's chunks are written together with its switch to `ready`, in one transaction. Deleting a document removes its chunks in the same transaction.
- ModelGateway is the only code that talks to LM Studio, for both chat and embeddings. An ArchUnit test fails the build if any other block uses the Spring AI model clients directly. Chat and embeddings have separate timeouts, and retries happen only on connection errors, never on slow responses (a timeout is not retried).
- EvaluationRunner is a separate client module that calls the running service's REST API. It is excluded from the default `mvnw verify` build, reads the API key from the environment, and runs on demand.

- Looks correct
- Request changes

[Answer]: Looks correct
