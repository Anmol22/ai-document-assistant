# Entities: u4-access-operations

Inputs:

- `inception/units-generation/unit-of-work.md` (U4) and `inception/units-generation/unit-of-work-story-map.md` (US4.1, US4.4, US5.1, US5.2)
- `inception/user-stories/stories.md`
- `inception/requirements-analysis/requirements.md` (FR5, FR6, FR8, NFR7, NFR8)
- `inception/domain-design/components.md` (AccessControl, Operations, ModelGateway)
- `inception/contract-design/contract-summary.md` (C1 health and error shape, C2 error catalogue)
- the u1 to u3 entities this Unit builds on (`ErrorCode`, `CatalogueException`)
- this stage's `functional-design-questions.md` (Q1 to Q4)

This Unit adds no database table and no migration. Its entities live in memory for the length of one request, or for the length of the process. The request-scoped ones (`RequestContext`, `ProblemResponse`, `HealthReport`) are never stored.

```yaml
entities:
  - name: ApiKey
    owner: AccessControl
    description: The one shared secret that unlocks every data endpoint. It is read from external configuration at startup (u1 BR5.3).
    attributes:
      - { name: value, type: text, required: true, constraints: "non-blank; held as bytes; never logged, never returned in any response, never written to a file the service creates" }
    constraints:
      - "there is exactly one key; the service has no users and no per-user identity (ADR-006)"
      - "compared to the presented header value in constant time (FR5.2)"

  - name: ExemptionRule
    owner: AccessControl
    description: One entry in the fixed list of requests that need no key.
    attributes:
      - { name: match,   type: enumeration, required: true, allowed: [exact-path, path-prefix] }
      - { name: path,    type: text, required: true, constraints: "starts with /; no query string" }
      - { name: methods, type: set, required: true, allowed: [GET, HEAD], constraints: "an exempt path is exempt for reading only; any other method needs the key" }
      - { name: reason,  type: text, required: true, allowed: [health, api-description, api-docs-page-assets] }
    constraints:
      - "the list is fixed in code and asserted exactly by a test (ADR-006); there is no setting that adds an entry"
      - "an entry applies only to a plain request URI: no ';', no '%', no backslash, no empty, '.' or '..' segment (u1 filter rule)"
      - "only the entries below exist; a path not listed needs the key, so an unknown path is unauthorized rather than not found"
    entries:
      - { match: exact-path,  path: "/actuator/health",              reason: health }
      - { match: exact-path,  path: "/v3/api-docs",                  reason: api-description }
      - { match: exact-path,  path: "/v3/api-docs/swagger-config",   reason: api-description }
      - { match: exact-path,  path: "/swagger-ui.html",              reason: api-docs-page-assets }
      - { match: path-prefix, path: "/swagger-ui/",                  reason: api-docs-page-assets }

  - name: RequestContext
    owner: Operations
    description: What the service knows about one request while it is being served.
    attributes:
      - { name: requestId, type: text, required: true, constraints: "1 to 64 characters from A-Z a-z 0-9 . _ -; either the caller's X-Request-Id or a generated random identifier" }
      - { name: source,    type: enumeration, required: true, allowed: [caller, generated] }
    constraints:
      - "created first, before the key check, so even a 401 carries an ID"
      - "removed from the logging context when the request ends, including when it fails, so the next request on the same thread never inherits it"

  - name: ErrorCode
    owner: Operations
    description: One entry of the stable error catalogue (contract C2). This Unit adds three entries to the u1 to u3 list.
    attributes:
      - { name: code,   type: text,    required: true, unique: true, constraints: "UPPER_SNAKE_CASE; stable within /api/v1; renaming or removing one is a breaking change" }
      - { name: status, type: integer, required: true, min: 400, max: 599 }
      - { name: title,  type: text,    required: true, constraints: "fixed text" }
      - { name: detail, type: text,    required: true, constraints: "fixed text, or built from a configured limit or a field name; never from input" }
    added_entries:
      - { code: UNAUTHORIZED,       status: 401, thrown_by: AccessControl }
      - { code: NOT_FOUND,          status: 404, thrown_by: Operations, note: "no endpoint at this path; additive within v1 (contract C2 ownership rule)" }
      - { code: METHOD_NOT_ALLOWED, status: 405, thrown_by: Operations, note: "the path exists but not for this method; additive within v1" }

  - name: ProblemResponse
    owner: Operations
    description: The one error body every failure uses (RFC 9457 Problem Details).
    attributes:
      - { name: type,      type: text,    required: true, constraints: "urn:docassistant:problem:<code in kebab-case>" }
      - { name: title,     type: text,    required: true, references: ErrorCode.title }
      - { name: status,    type: integer, required: true, references: ErrorCode.status }
      - { name: detail,    type: text,    required: true, constraints: "never contains document, chunk, question or answer text, a file name, or a configuration value" }
      - { name: instance,  type: text,    required: false, constraints: "the request path only, never the query string" }
      - { name: code,      type: text,    required: true, references: ErrorCode.code }
      - { name: requestId, type: text,    required: true, references: RequestContext.requestId }
    constraints:
      - "media type is application/problem+json"
      - "extension properties are limited to those the catalogue defines (existingDocumentId, unknownDocumentIds)"
      - "no stack trace, exception class name or exception message is ever a field"

  - name: ComponentStatus
    owner: Operations
    description: Whether one dependency answered its probe.
    attributes:
      - { name: name,   type: enumeration, required: true, allowed: [db, lmStudio] }
      - { name: status, type: enumeration, required: true, allowed: [UP, DOWN] }
    constraints:
      - "only the status is exposed; no URL, host, port, version, model name, error text or timing"

  - name: HealthReport
    owner: Operations
    description: The public answer to a health request.
    attributes:
      - { name: status,     type: enumeration, required: true, allowed: [UP, DEGRADED, DOWN] }
      - { name: components, type: set, required: true, references: ComponentStatus, constraints: "exactly two entries: db and lmStudio" }
    constraints:
      - "UP when both components are UP; DEGRADED when db is UP and lmStudio is DOWN; DOWN when db is DOWN"
      - "HTTP status is 200 for UP and 503 for DEGRADED and DOWN (contract C1)"

  - name: CachedProbe
    owner: Operations
    description: The remembered result of the last LM Studio reachability probe (Q1).
    attributes:
      - { name: status,    type: enumeration, required: true, allowed: [UP, DOWN] }
      - { name: checkedAt, type: instant, required: true, constraints: "taken from a monotonic clock so a clock change never makes a result look fresh or stale" }
    constraints:
      - "valid for healthCacheTtl (default 10 seconds); at most one probe is in flight; callers that arrive during a probe share its result"
      - "there is no result before the first request, so the first call probes"
      - "held in memory only; lost on restart"

  - name: LogEvent
    owner: Operations
    description: The shape every log line of this service follows, stated so it can be tested.
    attributes:
      - { name: requestId, type: text, required: true, constraints: "present on every line written while a request is served" }
      - { name: fields,    type: set, required: true, allowed: [documentId, chunkId, score, durationMs, status, code, method, exceptionClass, stackFrame], constraints: "identifiers, numbers, enumerations and class or method names only" }
    constraints:
      - "never contains: document text, chunk text, an excerpt, a question, an answer, the file name, the API key, an exception message, or a request or response body"
      - "lines written outside a request (startup, the ingestion worker) carry the document ID instead of a request ID"

  - name: AppConfig
    owner: Operations
    description: The settings this Unit adds. Everything else stays as u1 to u3 defined it.
    attributes:
      - { name: healthCacheTtl,      type: duration, required: true, default: "10s", min: "1s", constraints: "env HEALTH_CACHE_TTL" }
      - { name: healthProbeTimeout,  type: duration, required: true, default: "2s",  min: "100ms", constraints: "env HEALTH_PROBE_TIMEOUT; applies to each of the two probes" }
```

## Summary

Nine entities, none persisted. `ApiKey` and `ExemptionRule` are AccessControl's: one secret and a fixed five-entry exemption list that allows reading the health, API description and API documentation pages. `RequestContext`, `ErrorCode`, `ProblemResponse`, `ComponentStatus`, `HealthReport`, `CachedProbe`, `LogEvent` and `AppConfig` are Operations'. The unit adds three catalogue entries (`UNAUTHORIZED`, `NOT_FOUND`, `METHOD_NOT_ALLOWED`) and two settings (`HEALTH_CACHE_TTL`, `HEALTH_PROBE_TIMEOUT`).
