# Infrastructure Design Questions: u1-skeleton

Inputs: `construction/u1-skeleton/nfr-design/` (all files), `construction/u1-skeleton/functional-design/functional-spec.md`, `inception/domain-design/components.md`, `inception/contract-design/contract-summary.md`, team Deployment practice.

The deployment model is already fixed: Docker Compose on the laptop, with the service and PostgreSQL with pgvector in containers and LM Studio on the host. One packaging choice is open.

## Q1. [Platform engineer] Which runtime image should the service container use?

Why it matters: the image's size, patch cadence and shell access affect security and how easy it is to debug.

A. A multi-stage build: compile with the Maven Wrapper in an Eclipse Temurin 17 JDK image, run on an Eclipse Temurin 17 JRE image as a non-root user. Small, well patched, and it has a shell for debugging (recommended)
B. The same, but the runtime is a distroless Java 17 image: smaller attack surface, no shell
C. Spring Boot's buildpacks (`spring-boot:build-image`) with no Dockerfile
D. Not yet decided
X. Other (please specify)

[Answer]: X. Multi-stage Dockerfile — compile on Temurin 21 JDK, run on Temurin 21 JRE, non-root user. NOTE: Java 21, not 17 — Spring Boot 4.x needs a minimum of Java 17 but targets 21+, and we moved to Boot 4.1 + Spring AI 2.0, so the runtime must be 21. Keep the JRE's shell for debugging LM Studio connectivity from inside the container; record "switch to distroless once stable" as a future hardening step in an ADR. Non-root user throughout.
**Mode:** chat

## Q2. [Architect] Does the whole project move from Java 17 to Java 21?

Why it matters: Java 17 is in your original brief and constraint register (C-10), and Spring Boot 4.x still supports 17 as its minimum. Running on a Java 21 JRE while still compiling for 17 is valid, but it would mean the code can't use 21 features and the stated version would be ambiguous.

A. Yes: Java 21 everywhere. Compile with `release 21`, use the 21 JDK and JRE images, and update the README and constraint C-10 from 17 to 21 (with an ADR noting the change from the brief)
B. Compile for Java 17 (`release 17`, still meeting the brief) but build and run on the Temurin 21 JDK and JRE images
C. Not yet decided
D. Not applicable
X. Other (please specify)

[Answer]: A. Java 21 everywhere. Compile with release 21 on the Temurin 21 images, update README and C-10 to Java 21, ADR notes the change from the brief's Java 17 and that it follows from choosing Spring Boot 4.1 + Spring AI 2.0 (which target 21+). Rationale: targeting current LTS is the honest, defensible choice; compile-for-17-run-on-21 would forfeit Java 18–21 features while keeping all the 21 runtime risk, for no actual constraint (local-only deployment).
**Mode:** chat

## Consolidated Summary Confirmation

Does this all look correct before I generate the artifact?

- Java 21 everywhere: compile with `release 21` and build and run on Temurin 21. Constraint C-10 and the README say Java 21. An ADR records the change from the brief's Java 17, following from the Spring Boot 4.1 + Spring AI 2.0 choice.
- Service image: a multi-stage Dockerfile that builds with the Maven Wrapper on the Temurin 21 JDK and runs on the Temurin 21 JRE as a non-root user. The shell stays, for debugging LM Studio connectivity from inside the container. The ADR lists "switch to distroless once stable" as future hardening.
- Deployment as already decided: Docker Compose on the laptop with the service plus the `pgvector/pgvector` PostgreSQL image on a named volume. LM Studio runs on the host and is reached via `host.docker.internal`. Every setting comes from `.env`.
- The pipeline is the local build (`mvnw verify`) followed by Compose up and the smoke script. There is no CI server.

- Looks correct
- Request changes

[Answer]: Looks correct
