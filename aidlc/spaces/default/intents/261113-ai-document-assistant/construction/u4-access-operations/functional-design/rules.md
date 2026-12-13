# Business Rules: u4-access-operations

Inputs: `inception/units-generation/unit-of-work.md` (U4), `inception/units-generation/unit-of-work-story-map.md`, `inception/user-stories/stories.md` (US4.1, US4.4, US5.1, US5.2), `inception/requirements-analysis/requirements.md` (FR5.1 to FR5.3, FR6.1 to FR6.4, FR8.1, FR8.2, NFR7, NFR8), `inception/domain-design/components.md` (AccessControl, Operations), `inception/contract-design/contract-summary.md` (C1, C2), the u1 to u3 rules this Unit builds on (BR5.3, BR5.6, BR11.2, BR15.5), and this stage's `functional-design-questions.md` (Q1 to Q4).

Rule groups continue after u3's BR15, so every ID is unique across the service.

```yaml
rules:
  # --- Access control (BR16) ---
  - id: BR16.1
    statement: Every request needs the API key, except the requests the exemption list names.
    category: authorization
    applies_to: every HTTP request
    trigger: any request, before it reaches an endpoint
    logic: "IF the request matches no ExemptionRule THEN IF the X-API-Key header is absent or differs from the configured key THEN reject with UNAUTHORIZED ELSE continue. An unknown path, an unsupported method and a malformed request all need the key first, so they get 401 rather than 404, 405 or 400"
    violation: 401; the request goes no further
    source: FR5.1
  - id: BR16.2
    statement: The presented key is compared to the configured key in constant time.
    category: constraint
    applies_to: key check
    trigger: BR16.1
    logic: "Compare the two values byte for byte over their full length with a constant-time comparison; a different length is a mismatch and never ends the comparison early"
    violation: n/a
    source: FR5.2
  - id: BR16.3
    statement: Only reading the health, API description and API documentation pages is public, and only for a plain request address.
    category: authorization
    applies_to: exemption list
    trigger: BR16.1
    logic: "IF the method is GET or HEAD AND the raw request address is plain (no ';', '%' or backslash, no empty, '.' or '..' segment) AND its path equals an exact-path ExemptionRule or starts with the path-prefix rule THEN the request is exempt. Any other spelling, any other method and any other path needs the key. The list has five entries and a test asserts it exactly (ADR-006)"
    violation: 401 for a non-exempt request
    source: FR5.1, FR8.1, ADR-006, functional-design Q2
  - id: BR16.4
    statement: A rejected request gets one fixed 401 answer that reveals nothing about what was wrong.
    category: authorization
    applies_to: key check
    trigger: BR16.1 rejects
    logic: "Answer 401 with a Problem Details body (code UNAUTHORIZED, fixed title and detail, requestId) and the X-Request-Id header. The body and headers are identical whether the key was absent, empty, too short or wrong; the answer carries no WWW-Authenticate challenge. The log line records the method, whether a key was present, and the request ID, never the presented value"
    violation: n/a
    source: FR5.1, AC4.1.1, contract C2
  - id: BR16.5
    statement: The API documentation pages show only the shape of the API; every data call made from them is still checked.
    category: policy
    applies_to: documentation pages
    trigger: a call made from Swagger UI
    logic: "The OpenAPI description declares the X-API-Key header as the one security scheme for every data operation, so Swagger UI sends the key the user entered. A call without it gets the BR16.4 answer. The description contains no document, chunk or question text and no configuration value"
    violation: 401 on a data call without the key
    source: FR8.1, FR8.2
  - id: BR16.6
    statement: Swagger UI keeps the entered key only for the current page load.
    category: policy
    applies_to: Swagger UI
    trigger: a user enters the key in Swagger UI
    logic: "The UI is configured not to persist authorization: the key is gone when the page is reloaded or the tab is closed, and is never written to browser storage by the service's own configuration"
    violation: n/a
    source: FR8.2, functional-design Q4
  - id: BR16.7
    statement: The default deployment publishes the service port on the local machine only.
    category: constraint
    applies_to: Compose deployment
    trigger: docker compose up
    logic: "The published port mapping is 127.0.0.1:8080:8080; the database publishes no port. A test or review check fails if the mapping omits the 127.0.0.1 address"
    violation: build or review check fails
    source: NFR7

  # --- Request IDs and log safety (BR17) ---
  - id: BR17.1
    statement: Every request has a request ID, taken from the caller when it is well formed and generated otherwise.
    category: validation
    applies_to: every HTTP request
    trigger: first step of every request, before BR16.1
    logic: "IF X-Request-Id is present exactly once AND matches 1 to 64 characters from A-Z a-z 0-9 . _ - THEN use it, ELSE generate a new random identifier. A value with any other character, a longer value or a repeated header is not used and is not logged"
    violation: n/a
    source: FR6.2
  - id: BR17.2
    statement: The request ID is returned on every response and appears in every log line written while the request is served.
    category: constraint
    applies_to: every HTTP request
    trigger: response, log write
    logic: "Set the X-Request-Id response header on every response, including 401, error and exempt-path responses. Put the ID in the logging context before any other work and remove it when the request ends, even on failure. Work handed to another thread for the same request carries the ID with it; the background ingestion worker is not a request and logs the document ID instead"
    violation: n/a
    source: FR6.2, NFR8
  - id: BR17.3
    statement: Logs record identifiers, numbers and statuses, and never content.
    category: constraint
    applies_to: every log line
    trigger: any log write
    logic: "Allowed: request IDs, document IDs, chunk IDs, similarity scores, timings, status changes, error codes, HTTP methods, exception class names. Forbidden: document text, chunk text, excerpts, questions, answers, file names, the API key, exception messages, request or response bodies and headers. A question that is answered logs the retrieved chunk IDs, their scores and timings; an ingestion logs status changes by document ID"
    violation: a log-capture test fails the build
    source: FR6.3, NFR8
  - id: BR17.4
    statement: An unexpected error is logged by where it happened, never by what it said.
    category: constraint
    applies_to: error logging
    trigger: an exception reaches the central handler without a catalogue code
    logic: "Log one line at ERROR with the request ID, the exception class name and the top five stack frames (class, method, line). Do not log the exception message, its cause's message, or any suppressed message, because library messages can quote the request body"
    violation: n/a
    source: FR6.3, FR6.4, functional-design Q3
  - id: BR17.5
    statement: The API key never appears in a log line, a response or an error.
    category: constraint
    applies_to: every output
    trigger: any write
    logic: "No code path writes the configured key or a presented key value. The 401 log line records only whether a key was present"
    violation: a log-capture test fails the build
    source: FR6.3, project rule
  - id: BR17.6
    statement: The log rules are proven by a test that runs real flows with marker strings and reads the captured log.
    category: constraint
    applies_to: build
    trigger: mvnw verify
    logic: "A test uploads a document and asks a question whose text, the document's text and file name, and the API key are distinct marker strings, then forces a 401, a malformed body and an unexpected error. It captures every log line and asserts that none contains a marker and that each request's lines carry that request's ID"
    violation: build fails
    source: NFR8, AC5.2.2

  # --- Health (BR18) ---
  - id: BR18.1
    statement: The overall health is UP, DEGRADED or DOWN from the two component statuses.
    category: calculation
    applies_to: health report
    trigger: a health request
    logic: "IF db is UP AND lmStudio is UP THEN UP. IF db is UP AND lmStudio is DOWN THEN DEGRADED (the library can still be listed and cleared, but questions and new documents cannot be processed). IF db is DOWN THEN DOWN. The HTTP status is 200 for UP and 503 for DEGRADED and DOWN"
    violation: n/a
    source: FR6.1, contract C1
  - id: BR18.2
    statement: The health answer contains statuses only.
    category: constraint
    applies_to: health response
    trigger: a health request
    logic: "The body holds the overall status and the status of db and lmStudio. It never contains a URL, host, port, version, model name, error text, timing, document count or any configuration value, whatever the failure was. No other management endpoint is reachable"
    violation: a test fails the build
    source: FR6.1
  - id: BR18.3
    statement: The database is checked live on every call; LM Studio is checked at most once per cache window.
    category: policy
    applies_to: health probes
    trigger: a health request
    logic: "Probe the database on every call with healthProbeTimeout (default 2 s). For LM Studio reuse the last result while it is younger than healthCacheTtl (default 10 s); otherwise run one probe through the model gateway with healthProbeTimeout. Callers that arrive while a probe runs wait for and share its result. A health call therefore causes at most one LM Studio request per window, however many callers there are"
    violation: n/a
    source: FR6.1, functional-design Q1
  - id: BR18.4
    statement: A probe that fails, times out or throws makes that component DOWN and never makes health itself fail.
    category: constraint
    applies_to: health probes
    trigger: a probe error
    logic: "Treat any exception or timeout as DOWN for that component and answer normally. A health request never returns 500 and never exposes the error. A DOWN result is cached for the same window as an UP result"
    violation: n/a
    source: FR6.1, FR6.4
  - id: BR18.5
    statement: A change in a component's health is logged once, by component name.
    category: policy
    applies_to: health probes
    trigger: a probe result differs from the one before it
    logic: "Log one line with the component name and the new status. Repeated identical results log nothing, so an unattended health check cannot flood the log"
    violation: n/a
    source: derived from NFR8 (observability)

  # --- Central error handling (BR19) ---
  - id: BR19.1
    statement: Every failure is answered by one renderer in one shape.
    category: constraint
    applies_to: every error response
    trigger: any failure while serving a request
    logic: "Render RFC 9457 Problem Details with media type application/problem+json and the fields type, title, status, detail, code, requestId, plus instance (the request path only) and any extension property the catalogue defines. The requestId equals the X-Request-Id header. The 401 and the question body-size refusal, which answer before the controllers run, use the same renderer and the same fields"
    violation: n/a
    source: FR6.4, contract C2
  - id: BR19.2
    statement: The catalogue gains UNAUTHORIZED, NOT_FOUND and METHOD_NOT_ALLOWED, and existing codes never change.
    category: policy
    applies_to: error catalogue
    trigger: build
    logic: "Add UNAUTHORIZED (401), NOT_FOUND (404) and METHOD_NOT_ALLOWED (405). Do not rename, renumber or remove an existing code. A test lists the catalogue and asserts each code, its status and that every title and detail is fixed text"
    violation: build fails
    source: contract C2, FR6.4
  - id: BR19.3
    statement: No error response reveals internals or input.
    category: constraint
    applies_to: every error response
    trigger: BR19.1
    logic: "A response never contains a stack trace, an exception class name, an exception message, an SQL fragment, a file path, a configuration value, or any text taken from the request body or an uploaded file. The detail is the code's fixed text, or text built from a configured limit or a field name"
    violation: a test fails the build
    source: FR6.4
  - id: BR19.4
    statement: An error nobody mapped becomes INTERNAL_ERROR, and an unknown route or method gets its own code.
    category: policy
    applies_to: unmapped failures
    trigger: an exception without a catalogue code, or a request for an unknown path or method (after the key check)
    logic: "An unmapped exception answers INTERNAL_ERROR (500) and is logged by BR17.4. A request with a valid key for no endpoint answers NOT_FOUND (404); a known path with an unsupported method answers METHOD_NOT_ALLOWED (405) with an Allow header. Spring's default error body is never returned"
    violation: n/a
    source: FR6.4

```

## Rules summary

| Group | Rules | Stories |
|---|---|---|
| Access control | BR16.1 to BR16.7 | US4.1, US4.4 |
| Request IDs and log safety | BR17.1 to BR17.6 | US5.2 |
| Health | BR18.1 to BR18.5 | US5.1 |
| Central error handling | BR19.1 to BR19.4 | error responses (FR6.4), all stories |
