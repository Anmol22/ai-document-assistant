# Observability Design: u4-access-operations

Inputs: `nfr-requirements/observability-requirements.md` (NFR8.16 to NFR8.21), `nfr-requirements/tech-stack-decisions.md`, `functional-design/functional-spec.md` (WF-R) and `rules.md` (BR17, BR18.5, BR19.4), and `contract-summary.md` (C1, C2).

## 1. Correlation ID (NFR8.16, NFR8.17)

- `RequestIdFilter` stores the ID under the logging key `requestId` for the length of the request and sets the `X-Request-Id` response header before any other work, so every response, including a `401`, has it.
- The log pattern in `application.yml` prints it on every line: the level field becomes `%5p [%X{requestId:--}]`. Lines written outside a request (startup, the ingestion worker) show `-`. The ingestion worker lines carry the document ID in the message, as in u3.
- `ProblemRenderer` reads the ID from the request attribute the filter also sets, so a filter that answers before MVC (the key check) and the controller advice use the same value, and it equals the response header.
- No work for a request is handed to another thread in this service (no `@Async`, no executor used by controllers), so no context propagation is needed. If one is added later, a `TaskDecorator` that copies the key must come with it; an architecture test asserts the service has no `@Async` use.

## 2. What may be logged (NFR8.18)

Allowed: request IDs, document IDs, chunk IDs, scores, timings, statuses, error codes, methods, exception class names. Forbidden: content, file names, the key, exception messages and bodies.

The enforcement is a test, not a convention. `LogSafetyIT` gains these flows, with marker strings for the question, the document text, the file name and the key: a successful question, an ingestion, a `401`, a malformed body, a wrong method, an unknown path, and a forced unexpected exception whose message holds a marker. It captures every line at INFO and at DEBUG and asserts no marker appears and that each request's lines carry that request's ID. Spring's own DEBUG logs of request details are held at INFO by the existing logging configuration; the test fails if a new library logs a marker.

## 3. Unexpected errors (NFR8.19)

The catch-all handler writes one `ERROR` line:

```
request.error requestId=<id> class=<exception class> frames=<Class.method:line> <Class.method:line> ... (five)
```

The frames come from `getStackTrace()`, limited to five, formatted by the handler itself. The exception message, the cause's message and any suppressed messages are never read, and the exception is never passed to the logger as an argument, because the logger would print its message and stack trace.

## 4. Rejected requests (NFR8.21)

The key filter logs `request.unauthorized method=<m> keyPresent=<true|false>` at `WARN`. It does not log the path, the query string or the key. (The existing line is kept and gains the request ID from the logging context.)

## 5. Health change logging (NFR8.20)

`HealthTransitionLogger` keeps the last status of each component in an atomic reference and logs `health.changed component=<db|lmStudio> status=<UP|DOWN>` only when the status differs from the last one (and once for the first result). A health check that runs every few seconds with a steady status logs nothing.

## 6. Metrics, tracing, alerting, dashboards

None in v1. The health endpoint and the request ID are the two aids, as the scope decided. No SLI or SLO is defined for this Unit beyond the targets in the performance and reliability requirements.
