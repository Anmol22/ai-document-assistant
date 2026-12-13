# Tech Stack Decisions: u1-skeleton

Sources: `inception/requirements-analysis/requirements.md` (constraints), the feasibility constraint register (C-10 to C-13, C-30), team Testing Posture and Code Style, `inception/contract-design/contract-summary.md`, and `nfr-requirements-questions.md` (Q1, Q2).

| Area | Choice | Rationale |
|---|---|---|
| Language | Java 17 | Required by the initial description (C-10) |
| Framework | **Spring Boot 4.1.x** | Owner's decision (Q1): 3.5.x is past its open-source end-of-life (June 30, 2026), and 4.0.x support ends December 31, 2026. 4.1.x is supported to July 2027 |
| AI integration | **Spring AI 2.0.x** (OpenAI-compatible chat and embedding clients pointed at LM Studio) | Spring AI 2.x targets Boot 4.x; the two choices are locked together |
| PDF extraction | Spring AI's page-based PDF document reader (Apache PDFBox underneath) | Open source, and it gives text per physical page, which BR2.1 needs |
| Database | PostgreSQL with pgvector ≥ 0.8 (`pgvector/pgvector` image) | C-13; iterative index scans for u2's filtered search |
| Vector access | Plain JDBC (`JdbcClient`) with explicit SQL, not the framework's vector-store abstraction | ADR-002 needs chunks stored in the same transaction as the document status, and C3 needs page-level metadata columns. A hand-written repository keeps both explicit and testable |
| Migrations | Flyway | Forward-only versioned migrations (team Deployment) |
| Build | Maven with the Maven Wrapper | Team Testing Posture |
| Tests | JUnit 5, Mockito, AssertJ, Testcontainers (pgvector image), ArchUnit, JaCoCo (80% line floor) | Team Testing Posture; ADR-003 |
| Formatting | Spotless with palantir-java-format | Team Code Style |
| Runtime packaging | Docker image (multi-stage build, JRE 17 runtime) plus Docker Compose with Postgres. LM Studio runs on the host | Team Deployment |
| Models (pinned in u1) | Chat: Qwen2.5-7B-Instruct (4-bit). Embeddings: nomic-embed-text-v1.5, 768 dimensions. The pin is confirmed once both load in LM Studio | Delivery-planning Q3 |

Exact patch versions of Spring Boot, Spring AI, pgvector and the plugins are checked against Maven Central or Docker Hub when the code is generated, then pinned in the POM and Compose file.

## Build Quality Requirements

| ID | Requirement | Verified by |
|---|---|---|
| NFR9.1 | `mvnw verify` enforces JaCoCo line coverage ≥ 80%, excluding only the application main class. The page-mapping and citation tests are written before their implementation | Build fails below the floor; the commit order shows tests first |
| NFR10.1 | `mvnw verify` runs `spotless:check` with palantir-java-format and fails on unformatted code | Build |

## ADR-007: Build on the current Spring line (Boot 4.1 + Spring AI 2.0)

**Status:** Accepted (2026-11-15, owner, Q1)

**Context:** This is a new portfolio project, built in November 2026 and shown publicly. Spring Boot 3.5.x reached open-source end-of-life on June 30, 2026, and 4.0.x support ends December 31, 2026. Spring AI's major versions are tied to Boot's: 1.1.x targets Boot 3.5, and 2.x targets Boot 4.x.

**Decision:** Use Spring Boot 4.1.x with Spring AI 2.0.x on Java 17.

**Consequences:**
- *Positive:* the project starts on a supported line that runs to July 2027 and shows current practice.
- *Negative:* Spring AI 2.0 has thinner documentation and community answers than 1.x, so some integration details may need source-level checking.
- *Security:* staying on a supported line keeps security patches available. Confidentiality controls (allow-list, gateway) do not depend on the version.

**Alternatives Rejected:**
- *Spring Boot 3.5.x + Spring AI 1.1.x:* the most examples to lean on, but an end-of-life base for a new project.
- *Spring Boot 4.0.x:* its support window closes in about six weeks.

## ADR-008: Model timeouts are limits, the p95 is a target

**Status:** Accepted (2026-11-15, owner, Q2)

**Context:** NFR1 sets a 15 s p95 target. ADR-003 needs separate chat and embedding timeouts that are not retried.

**Decision:** Chat 30 s, embeddings 60 s per batch, connect 5 s, all configurable. The 15 s p95 is measured by the evaluation and never enforced mid-request.

**Consequences:**
- *Positive:* correct but slow answers complete and are measured, so the data shows what to tune.
- *Negative:* a stuck model call can hold a request for up to 30 s.
- *Security:* none.

**Alternatives Rejected:**
- *A hard 15 s chat cap:* it would turn slow answers into errors and lose the latency data.
