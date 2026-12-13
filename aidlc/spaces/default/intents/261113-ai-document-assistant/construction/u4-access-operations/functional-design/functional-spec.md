# Functional Specification: u4-access-operations

## Purpose and stories

This Unit makes the service safe to reach and easy to operate. It finishes the key check (the health, API description and documentation exemptions), gives every request an ID that follows it into the logs, adds a health endpoint, publishes the API description and Swagger UI, and puts every error behind one central renderer.

Inputs: `unit-of-work.md` (U4), `unit-of-work-story-map.md`, `stories.md`, `requirements.md`, `components.md` (AccessControl, Operations, ModelGateway) and `contract-summary.md` (C1 and C2).

| Story | What it needs | Rules |
|---|---|---|
| US4.1 Only key holders can use the API | the key check, the exemption list, the 401 answer, the localhost port | BR16.1 to BR16.4, BR16.7 |
| US4.4 Try the API from a browser page | API description, Swagger UI, key entry that is not remembered | BR16.3, BR16.5, BR16.6 |
| US5.1 Check the service's health | health with two component statuses | BR18.1 to BR18.5 |
| US5.2 Trace a request without exposing content | request IDs, log content rules, a log-capture test | BR17.1 to BR17.6 |

What already exists from u1 to u3 and is extended here, not rebuilt: the key filter (constant-time compare, plain-address rule), the error catalogue and the Problem Details handler, the startup refusal for a blank key (u1 BR5.3), and the Compose port mapping `127.0.0.1:8080:8080`. What does not exist yet: request IDs, the log context, the health endpoint, the API description and Swagger UI, the `requestId` field in error bodies, a catch-all for unexpected errors, and the three new catalogue codes.

## Order of the request pipeline

Every request passes the same steps in the same order. The order is part of the design: the ID must exist before the key check so that a 401 carries one, and the key check must run before anything reads the request.

1. **Request ID** (BR17.1, BR17.2). Take or generate the ID, put it in the logging context, set the response header.
2. **Key check** (BR16.1 to BR16.4). Exempt requests skip it; every other request needs the key.
3. **Endpoint**. Documents, questions, health, API description or documentation page.
4. **Error rendering** (BR19). Any failure from steps 2 or 3 is turned into one Problem Details body.
5. **Cleanup**. The ID leaves the logging context, whatever happened.

## WF-A: Check access (every request)

1. The request arrives with or without an `X-API-Key` header.
2. Decide whether the request is exempt (BR16.3): the method is `GET` or `HEAD`, the raw address is plain, and the path is one of the five listed. The list:

   | Path | Match | Why |
   |---|---|---|
   | `/actuator/health` | exact | health (FR6.1) |
   | `/v3/api-docs` | exact | API description (FR8.1) |
   | `/v3/api-docs/swagger-config` | exact | Swagger UI reads its settings here |
   | `/swagger-ui.html` | exact | the short address that redirects to the page |
   | `/swagger-ui/` | prefix | the page and its scripts, styles and icons |

3. If exempt, go to the endpoint.
4. Otherwise compare the presented key with the configured key in constant time (BR16.2).
5. If they match, go to the endpoint. If not, answer 401 `UNAUTHORIZED` (BR16.4). The answer is the same for a missing, empty, short or wrong key. The log line says only that a key was or was not present.

A request for an address nobody serves, with no key, gets 401, not 404 (BR16.1): the service does not tell an unauthenticated caller which paths exist. With a valid key it gets `NOT_FOUND` (BR19.4).

## WF-R: Give a request its ID and keep logs content-free

1. Read `X-Request-Id`. If it appears once and is 1 to 64 characters from `A-Z a-z 0-9 . _ -`, use it. Otherwise generate a random one (BR17.1). A rejected value is never logged, because it is the caller's text.
2. Put the ID in the logging context and set the `X-Request-Id` response header (BR17.2).
3. Every log line written while the request is served carries the ID. Background ingestion is not a request: its lines carry the document ID.
4. When the request ends, remove the ID from the context, even if the request failed.
5. Logs may hold identifiers, numbers, statuses, error codes, methods and exception class names; never content, file names, the key, exception messages or bodies (BR17.3, BR17.5). An unexpected error is logged as class name plus the top five stack frames (BR17.4).
6. A build-time test proves this with real flows and marker strings (BR17.6).

## WF-H: Answer a health request

```mermaid
sequenceDiagram
    participant C as Caller
    participant H as Health
    participant D as Database
    participant G as ModelGateway
    C->>H: GET /actuator/health
    H->>D: probe (live, 2 s timeout)
    alt cached LM Studio result is younger than 10 s
        H-->>H: reuse it
    else
        H->>G: isReachable (2 s timeout)
        G-->>H: UP or DOWN
    end
    H-->>C: 200 UP, or 503 DEGRADED or DOWN, statuses only
```
<!-- Text fallback: the caller asks for health. The service probes the database live. For LM Studio it reuses a result younger than 10 seconds, otherwise it asks the model gateway once. It answers 200 for UP, or 503 for DEGRADED or DOWN, with statuses only. -->

1. Probe the database now (BR18.3). Any error or timeout is DOWN (BR18.4).
2. Take the LM Studio status from the cache if it is younger than `healthCacheTtl`; otherwise run one probe and store the result. Callers that arrive during a probe wait for it (BR18.3).
3. Combine (BR18.1): both UP is `UP`; database UP with LM Studio DOWN is `DEGRADED`; database DOWN is `DOWN`.
4. Answer with the overall status and the two component statuses only (BR18.2), HTTP 200 for `UP` and 503 otherwise.
5. If a component's status differs from its previous result, log one line naming the component (BR18.5).

A health request never fails with 500 and never calls anything else (BR18.4).

## WF-D: Browse and call the API from Swagger UI

1. The user opens `/swagger-ui.html`. It redirects to the page, and the page, its files and `/v3/api-docs` load with no key (BR16.3).
2. The page lists every endpoint of `/api/v1` and declares one security scheme, the `X-API-Key` header (BR16.5).
3. The user enters the key through the page's Authorize button. It is held for this page load only (BR16.6).
4. Calls made from the page send the key. Without it, the call gets 401 like any other client (BR16.4).

## WF-E: Render an error

1. A failure happens in the key check or in an endpoint.
2. If it carries a catalogue code, use that code. Otherwise map it: an unreadable body or a wrongly typed value is `MALFORMED_REQUEST`; a valid-key request for no endpoint is `NOT_FOUND`; a known path with the wrong method is `METHOD_NOT_ALLOWED`; anything else is `INTERNAL_ERROR` and is logged by class and frames (BR19.4, BR17.4).
3. Build the body from the code's fixed texts (BR19.1, BR19.3) and add `requestId` and `instance`.
4. Answer with media type `application/problem+json`.

The key check and the question body-size filter answer before the controllers run; they use the same renderer, so their bodies have the same fields as every other error (BR19.1).

## State: LM Studio health result

```mermaid
stateDiagram-v2
    [*] --> Unknown
    Unknown --> Probing: first health request
    Probing --> Fresh: probe answered UP or DOWN
    Fresh --> Fresh: request within 10 s, no probe
    Fresh --> Probing: request after 10 s
```
<!-- Text fallback: the LM Studio result starts unknown. The first health request starts a probe. When it answers, the result is fresh for 10 seconds and is reused without probing. The first request after that starts a new probe. -->

The overall status is not stored: it is worked out from the two component statuses on every request.

| Database | LM Studio | Overall | HTTP |
|---|---|---|---|
| UP | UP | UP | 200 |
| UP | DOWN | DEGRADED | 503 |
| DOWN | UP | DOWN | 503 |
| DOWN | DOWN | DOWN | 503 |

## Error responses (catalogue C2; rendered centrally)

| Code | Status | Raised by | New in u4 |
|---|---|---|---|
| `UNAUTHORIZED` | 401 | AccessControl | yes |
| `MALFORMED_REQUEST` | 400 | Operations | no |
| `INVALID_QUESTION`, `UNKNOWN_DOCUMENT_IDS` | 400 | QuestionAnswering | no |
| `MISSING_FILE`, `EMPTY_UPLOAD` | 400 | DocumentLibrary | no |
| `DOCUMENT_NOT_FOUND` | 404 | DocumentLibrary | no |
| `NOT_FOUND` | 404 | Operations | yes |
| `METHOD_NOT_ALLOWED` | 405 | Operations | yes |
| `DUPLICATE_DOCUMENT` | 409 | DocumentLibrary | no |
| `FILE_TOO_LARGE` | 413 | DocumentLibrary | no |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | DocumentLibrary | no |
| `LLM_BUSY` | 429 | ModelGateway | no |
| `INTERNAL_ERROR` | 500 | Operations | no |
| `LLM_UNAVAILABLE` | 503 | ModelGateway | no |

Every body has `type`, `title`, `status`, `detail`, `code` and `requestId`, plus `instance`; `detail` is fixed text or built from a configured limit or field name only.

## Configuration

| Setting | Default | Env |
|---|---|---|
| `healthCacheTtl` | 10s | `HEALTH_CACHE_TTL` |
| `healthProbeTimeout` | 2s | `HEALTH_PROBE_TIMEOUT` |
| API key | none; the service refuses to start without it (u1) | existing `API_KEY` |
| published port | `127.0.0.1:8080` | Compose file (no new setting) |

## Assumptions

These are defaults the design chose because no requirement or answer settles them. Say at the approval step if any is wrong.

- **Request ID format.** A caller's ID is accepted if it is 1 to 64 characters from `A-Z a-z 0-9 . _ -`. FR6.2 says "well-formed" and does not define it. This set covers UUIDs, ULIDs, hex trace IDs and typical gateway IDs, and cannot carry spaces, quotes or line breaks into a log line.
- **No lockout after wrong keys.** The service does not slow down or block a caller after repeated 401s. The port is bound to the local machine by default and there is one owner, and no requirement asks for it. Failed attempts are logged by method and "key present or not", so they can be seen.
- **Three new catalogue codes.** `UNAUTHORIZED` is already listed in contract C2 for this Unit. `NOT_FOUND` and `METHOD_NOT_ALLOWED` are added so that Spring's default error body, which has a different shape and echoes the path and method, never reaches a caller. Adding a code is additive within `/api/v1`.
- **An unknown path without a key is 401.** An unauthenticated caller cannot learn which paths exist.
- **Exempt paths allow reading only.** `GET` and `HEAD` on the five listed paths; any other method needs the key.
- **Health shows `DEGRADED` as 503.** Contract C1 gives 503 for "DOWN or degraded", so a plain "is it 200?" check treats a degraded service as unhealthy.
- **No other management endpoints.** Only `/actuator/health` is reachable. Metrics, environment and info endpoints are not exposed (FR6.1: no configuration values).
- **No new Compose healthcheck for the app container.** The release script's smoke check (u6) calls the health endpoint; adding a container healthcheck is outside this Unit.

## Derived views

### Entity relationships

Derived from `entities.md`.

```mermaid
erDiagram
    ExemptionRule }o--|| ApiKey : "decides whether the key is needed"
    RequestContext ||--o{ LogEvent : "stamps"
    RequestContext ||--o| ProblemResponse : "named in"
    ErrorCode ||--o{ ProblemResponse : "supplies fixed texts"
    HealthReport ||--|{ ComponentStatus : "holds two"
    CachedProbe ||--|| ComponentStatus : "supplies lmStudio"
```
<!-- Text fallback: the exemption list decides whether the API key is needed. Each request context stamps its log events and is named in any error response. Each error code supplies the fixed texts of the error responses that use it. A health report holds two component statuses, and the cached probe supplies the LM Studio one. -->

### Rules summary

Derived from `rules.md`.

| Group | Rules | Stories |
|---|---|---|
| Access control | BR16.1 to BR16.7 | US4.1, US4.4 |
| Request IDs and log safety | BR17.1 to BR17.6 | US5.2 |
| Health | BR18.1 to BR18.5 | US5.1 |
| Central error handling | BR19.1 to BR19.4 | FR6.4, all stories |

## Decisions recorded

- **LM Studio health is cached for 10 seconds (Q1, option B).** The health endpoint is public, so a probe on every call would let any caller load LM Studio. The database check stays live because it is cheap. The cost is that a recovery can show up to 10 seconds late.
- **Documentation exemption is a prefix (Q2, option B).** Swagger UI loads many static files whose names change with the library version, so the list of exact paths would break on every upgrade. `GET` and `HEAD` under `/swagger-ui/` plus exact `/v3/api-docs` is exempt, and the plain-address rule still applies to every one.
- **Unexpected errors are logged by class and top five frames (Q3, option A).** Library messages can quote the request body, which could be a question. Class and frames say where it failed without saying what it was given.
- **Swagger UI does not remember the key (Q4, option A).** The user enters it once per page load. FR8.2 asks for "once", and browser storage would keep the key after the tab is closed.
