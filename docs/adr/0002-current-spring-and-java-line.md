# ADR 0002: Build on the current Spring line (Spring Boot 4.1, Spring AI 2.0) and Java 21

**Status:** Accepted (2026-11-15, owner). Carries ADR-007 and ADR-009 from the u1 design.

## Context

This is a new portfolio project, built in November 2026 and shown publicly. Spring Boot 3.5.x
reached open-source end of life on June 30, 2026, and 4.0.x support ends on December 31, 2026.
Spring AI's major versions follow Boot's: 1.1.x targets Boot 3.5 and 2.x targets Boot 4.x. The
initial brief said Java 17; Java 21 is an LTS release that matches the chosen framework line.

## Decision

- **Spring Boot 4.1.2** (parent POM) with **Spring AI 2.0.2** (BOM), pinned in `pom.xml`.
- Compile with `release 21`; build and run on Eclipse Temurin 21 (`Dockerfile`).

Versions checked against Maven Central on 2026-11-15: Spring Boot 4.1.2 and Spring AI 2.0.2 are the
newest releases of their lines. The database image is pinned to `pgvector/pgvector:0.8.7-pg17`
(Docker Hub).

## Implementation notes

- Spring AI 2.0's OpenAI module is built on the official OpenAI Java SDK (OkHttp underneath). The
  gateway therefore builds the SDK clients itself: explicit, validated base URLs, connect and read
  timeouts per client, the SDK's own retries switched off, and no `Authorization` header (LM Studio
  needs none). If no base URL were given, the SDK would default to OpenAI's cloud address, which is
  why the guard runs before any client exists.
- Spring Boot 4 moved auto-configuration into separate modules, so the POM adds
  `spring-boot-starter-flyway` (Flyway auto-configuration) and `spring-boot-starter-webmvc-test`
  (MockMvc slice tests).
- Testcontainers 2.x is managed by Boot 4.1 (`testcontainers-postgresql`, `testcontainers-junit-jupiter`).

## Consequences

- *Positive:* the project starts on a line supported until July 2027, with Java 18-21 features
  (records, pattern matching for `switch`).
- *Negative:* Spring AI 2.0 has thinner documentation than 1.x, so integration details were checked
  against its sources. Java 21 departs from the brief's Java 17 and is one LTS behind Java 25.
- *Security:* supported lines keep receiving security patches. The confidentiality controls do not
  depend on the version.

## Alternatives rejected

- *Spring Boot 3.5.x + Spring AI 1.1.x:* most examples, but an end-of-life base for a new project.
- *Spring Boot 4.0.x:* its support window closes in about six weeks.
- *Java 17 everywhere, or compile for 17 and run on 21:* forfeits the newer language features for no
  real constraint in a local-only deployment.
