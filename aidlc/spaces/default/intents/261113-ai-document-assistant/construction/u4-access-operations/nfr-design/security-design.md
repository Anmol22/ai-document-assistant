# Security Design: u4-access-operations

Inputs: `nfr-requirements/security-requirements.md` (NFR7.10 to NFR7.17, NFR2.6), `nfr-requirements/tech-stack-decisions.md`, `functional-design/functional-spec.md` and `rules.md` (BR16 to BR19), `contract-summary.md` (C1, C2), and the project rules in `memory/project.md`.

## 1. Request pipeline and order

```mermaid
flowchart LR
    R[Request] --> A[RequestIdFilter]
    A --> B[ApiKeyFilter]
    B -->|exempt or key valid| C[QuestionBodyLimitFilter]
    B -->|no or wrong key| X[401 UNAUTHORIZED]
    C --> D[Controllers and health]
    D --> E[ProblemHandler on failure]
```
<!-- Text fallback: a request passes the request-ID filter, then the key filter, then the question body-size filter, then the controllers. A request without a valid key stops at the key filter with a 401. A failure in a controller is turned into a Problem Details body by the central handler. -->

The three servlet filters are registered at `HIGHEST_PRECEDENCE + 5`, `+ 10` and `+ 20`. The key filter (`+ 10`) and the body-size filter (`+ 20`) already have these positions from u1 and u2; this Unit adds the `+ 5` filter in front. The order means a `401` is always answered before the question body-size limit is checked, so an unauthenticated caller can neither learn the limit nor make the service read its body.

## 2. Exemption policy (NFR7.10, NFR7.11)

One class, `ExemptionPolicy` (package `security`), owns the list and nothing else decides it. It answers `isExempt(method, rawUri, pathWithinApplication)`:

1. Reject unless the method is `GET` or `HEAD`.
2. Reject unless the raw request address is plain (the existing rule: no `;`, `%` or backslash, no empty, `.` or `..` segment).
3. Compare the container-normalized path, case-sensitively, with the four exact entries; or accept it when it starts with `/swagger-ui/`.

Any failure means "not exempt", so the key is required. Defaults are closed: a new path, method or spelling is public only if a developer adds it to the list, and a test compares the list with the five entries exactly.

Cases the parameterized test covers, beyond the ones in NFR7.11: a trailing slash (`/actuator/health/`), a leading double slash (`//actuator/health`), a backslash, an encoded dot (`/swagger-ui/%2e%2e/api/v1/documents`), a method override header (`X-HTTP-Method-Override: GET` on a `POST`; the override is ignored because the key filter reads the real method), `OPTIONS`, `POST`, `PUT` and `DELETE` on every exempt path, and an upper-case `/Actuator/Health`.

## 3. The 401 answer (NFR7.12)

`ApiKeyFilter` answers through the shared `ProblemRenderer` (section 6). The status, headers and body bytes are the same for every kind of failure, except the `requestId`. The filter sets no `WWW-Authenticate` header. An unknown path without a key gets the same `401`, so unauthenticated callers cannot list the paths. Its log line holds the method and whether a key was present, never the value and never the query string (NFR8.21).

## 4. Closing the other management endpoints (NFR7.14)

**Decision: Spring Boot Actuator is not added.** This replaces the "Actuator with only `health` exposed" row of `tech-stack-decisions.md`, and the reason is that Actuator serves `/actuator/health/{component}` and group paths whenever the health endpoint is exposed, and no setting removes them; making the path list safe would mean fighting the library's defaults, and the project's `pom.xml` does not contain Actuator today. The design instead needs nothing from it:

- `HealthController` (package `operations`) maps the single path `/actuator/health` (the path contract C1 fixes). It calls `DbProbe` and `LmStudioProbe` and passes their two statuses to `HealthStatusAggregator`, then writes the body in the shape of contract C1. There is no `HealthEndpoint` bean, no health indicator and no health contributor, so nothing can add a field the controller does not copy.
- No other `/actuator/...` path exists, because no management library is on the classpath. `/actuator`, `/actuator/env`, `/actuator/info`, `/actuator/health/db` and `/actuator/health/liveness` have no mapping, so with a valid key they get `NOT_FOUND`, and without one they get `401`. The NFR7.14 test checks exactly these five paths.
- The `/actuator/health` path is exempt only for `GET` and `HEAD` and only as the exact string; `/actuator/health/` and every longer path need the key (section 2).

The controller copies only the overall status and the two component statuses into its own record type, so no future change can leak a value through health by accident. The dependencies this Unit adds are springdoc only (section 5).

## 5. Swagger UI and the API description (NFR7.13, NFR2.6)

- springdoc is configured with `persistAuthorization` set to `false`.
- One `OpenApiCustomizer` adds the `X-API-Key` header as the only security scheme and applies it to every operation under `/api/v1`. Health is marked as needing no key.
- The `servers` entry is relative (`/`), so the description names no host.
- A test fetches `/v3/api-docs` and asserts each `/api/v1` operation (and so AC4.4.1's "lists every endpoint") appears, that the description contains no sentinel text, and that `persistAuthorization` is false in `/v3/api-docs/swagger-config`.
- All of Swagger UI's files come from the application's own packaged files. The architecture test that allows only `gateway` to use model clients stays green, and no HTTP client class is added outside `gateway` (NFR2.6).

## 6. One error renderer for filters and controllers (NFR7.17)

`ProblemRenderer` (package `operations`) is a plain class with two methods:

- `ResponseEntity<ProblemDetail> render(code, detail, properties)` for the controller advice;
- `String json(code, requestId, instance)` and `void write(response, code)` for filters that answer before Spring MVC runs.

Both read the code's fixed title and detail, add `requestId` and `instance` (path only, no query string), and use media type `application/problem+json`. The detail never comes from input. The advice's catch-all handler logs by class and frames (section 7 of `observability-design.md`) and renders `INTERNAL_ERROR`; if rendering itself throws, the response falls back to a constant string for `INTERNAL_ERROR`.

## 7. Request IDs as untrusted input (NFR7.15)

`RequestIdFilter` accepts the incoming value only when the header appears exactly once and matches `[A-Za-z0-9._-]{1,64}`. Anything else is replaced by a random identifier. A rejected value is never logged and never echoed, so it cannot add a line break, a quote or a field to a log line.

## 8. Port binding and secrets (NFR7.16)

The Compose file keeps `127.0.0.1:8080:8080` and publishes no database port. A test parses `docker-compose.yml` and fails if the mapping lacks the address or the database service has a `ports` entry. The API key is read once into a byte array and is never in a log call, a response, an exception message or a Swagger UI default value.
