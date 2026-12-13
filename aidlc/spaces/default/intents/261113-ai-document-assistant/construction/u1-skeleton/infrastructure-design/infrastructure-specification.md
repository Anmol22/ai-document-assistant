# Infrastructure Specification: u1-skeleton

Inputs: `construction/u1-skeleton/nfr-design/` (security-, performance-, scalability-, reliability-, observability-design.md, logical-components.md), `construction/u1-skeleton/functional-design/functional-spec.md`, `inception/domain-design/components.md`, `inception/contract-design/contract-summary.md`, team Deployment practice, and `infrastructure-design-questions.md` (Q1, Q2).

## Deployment

| Facet | Choice | Rationale |
|---|---|---|
| Compute model | Containers via Docker Compose on the owner's Windows laptop: `app` (the Spring Boot service) and `db` (PostgreSQL with pgvector). LM Studio runs natively on the host | Team Deployment; LM Studio stays outside Docker (C-11) |
| Runtime | **Java 21** (compiled with `release 21`) on Eclipse Temurin 21 | Owner decision Q2, ADR-009 |
| Image | Multi-stage Dockerfile. The build stage uses `eclipse-temurin:21-jdk` and runs the Maven Wrapper (`package -DskipTests`; tests run in `mvnw verify` before any image build). The runtime stage uses `eclipse-temurin:21-jre` with a non-root `app` user (UID 10001) and the shell kept for debugging | Owner decision Q1; ADR-010 |
| Networking | Compose default bridge network. `app` reaches `db` by service name, and reaches LM Studio at `http://host.docker.internal:1234/v1`, with `extra_hosts: host.docker.internal:host-gateway` for Linux hosts. `app` publishes port 8080 on `127.0.0.1` only. `db` publishes no port by default | NFR2.x allow-list; NFR7 localhost binding (pulled forward from u4 at no cost) |
| Storage | Named volume `pgdata` mounted at PostgreSQL's data directory | NFR5.1 |
| Environments | One environment: the laptop. A later shared host uses the same Compose file with a different `.env` | C-33, NFR11.1 |
| Configuration | `.env` (git-ignored) loaded by Compose `env_file`. `.env.example` is committed with placeholders for every key | NFR7.2, NFR11.1 |
| IaC approach | `docker-compose.yml` plus `Dockerfile` in the repository are the infrastructure as code. No cloud resources | No cloud deployment in v1 |
| Sizing | `app`: JVM `-XX:MaxRAMPercentage=75`, no hard container limit in v1. `db`: image defaults. Revisit after the 800-page measurement in u3 | NFR6, ADR-002 memory note |
| Health ordering | `db` has a `pg_isready` healthcheck, and `app` waits with `depends_on: condition: service_healthy` | Startup reliability |

## Infrastructure Services

| Service | Role | Configuration | Notes |
|---|---|---|---|
| PostgreSQL with pgvector (`pgvector/pgvector:pg17`, exact tag pinned at code generation; pgvector ≥ 0.8) | database | Database `docassistant`; credentials from `.env`; `vector` extension enabled by the first Flyway migration; HNSW cosine index on `chunks.embedding` | Single instance, no replication (C-33) |
| LM Studio (host) | third-party API (local) | OpenAI-compatible server on port 1234. Chat model Qwen2.5-7B-Instruct (4-bit) and embedding model nomic-embed-text-v1.5 (768 dimensions), pinned when they are confirmed to load | Not containerised. The allow-list includes `host.docker.internal` |

Shared infrastructure across Units: not applicable as a separate table. All Units add code to the same `app` service and the same database (one modular monolith).

## ADR-009: Java 21 instead of the brief's Java 17

**Status:** Accepted (2026-11-15, owner, Q2)

**Context:** The initial brief and constraint C-10 said Java 17. The owner then chose Spring Boot 4.1 with Spring AI 2.0 (ADR-007). That line still supports Java 17 as its minimum but targets newer Java. Java 21 is an LTS release; Java 25 (September 2025) is the newest LTS.

**Decision:** Compile with `release 21` and build and run on Temurin 21. C-10 and the README now say Java 21.

**Consequences:**
- *Positive:* the project targets a supported LTS that matches the framework line and can use Java 18–21 features (records, pattern matching for switch, virtual threads).
- *Negative:* this departs from the written brief, recorded here. It is one LTS behind the newest (25), a possible later upgrade.
- *Security:* LTS runtimes receive security updates. There is no change to confidentiality controls.

**Alternatives Rejected:**
- *Compile for 17 and run on 21:* forfeits Java 18–21 features while carrying the 21 runtime risk, for no real constraint (local-only deployment).
- *Stay on Java 17 everywhere:* meets the brief literally, but sits behind the chosen framework line.

## ADR-010: Temurin JRE runtime image now, distroless later

**Status:** Accepted (2026-11-15, owner, Q1)

**Context:** The skeleton's first risk is container-to-host connectivity to LM Studio (R5), which is easiest to debug with a shell inside the container.

**Decision:** Use `eclipse-temurin:21-jre` as the runtime base, running as a non-root user, with the shell kept.

**Consequences:**
- *Positive:* in-container debugging (`curl` to LM Studio, DNS checks) is possible during the skeleton and tuning.
- *Negative:* a larger attack surface than distroless.
- *Security:* the non-root user is used throughout, and the port is bound to localhost. **Future hardening:** switch the runtime stage to a distroless Java 21 image once the integration is stable, and track this as a follow-up in the README.

**Alternatives Rejected:**
- *Distroless now:* no shell while connectivity is still being proven.
- *Buildpacks:* less explicit control over the user and layers, and a heavier dependency on tooling.
