# ADR 0003: Temurin JRE runtime image now, distroless later

**Status:** Accepted (2026-11-15, owner). Carries ADR-010 from the u1 design.

## Context

The walking skeleton's first risk is container-to-host connectivity to LM Studio: Docker reaching
`host.docker.internal:1234` through the Windows firewall. That is easiest to debug with a shell inside
the container (`curl`, DNS checks).

## Decision

- The `Dockerfile` is multi-stage: `eclipse-temurin:21-jdk` builds the jar with the Maven Wrapper
  (`package -DskipTests`; tests already ran in `mvnw verify`), and `eclipse-temurin:21-jre` runs it.
- The runtime runs as a non-root user (UID 10001) and keeps the shell for debugging.
- The service port is published on `127.0.0.1:8080` only.

## Consequences

- *Positive:* in-container debugging is possible while the LM Studio integration is proven.
- *Negative:* a larger attack surface than a distroless image.
- *Security:* non-root throughout, localhost-only port, no secrets in the image (all settings come
  from `.env` at run time).

## Follow-up (hardening)

Switch the runtime stage to a distroless Java 21 image once the integration is stable, and track it
in the README (u6).

## Alternatives rejected

- *Distroless now:* no shell while connectivity is still being proven.
- *Cloud Native Buildpacks:* less explicit control over the user and layers, and heavier tooling.
