# Functional Design Questions: u4-access-operations

Unit: u4-access-operations (AccessControl and Operations). Stories: US4.1, US4.4, US5.1, US5.2 (`unit-of-work-story-map.md`). Requirements: FR5.1-FR5.3, FR6.1-FR6.4, FR8.1-FR8.2, NFR7, NFR8.

Already settled upstream, so not asked again: the health path is `/actuator/health` and returns 503 when the overall status is DOWN or DEGRADED (contract C1); the 401 is rendered as Problem Details with code `UNAUTHORIZED` (contract C2); the Compose port is already bound to `127.0.0.1` (US4.1, AC4.1.4). Request IDs, health, springdoc and the log-safety checks do not exist in the code yet. The API key filter, the error catalogue and the central handler exist from u1 to u3 and are extended here.

Four decisions need your judgement. Everything else the design settles with a stated default under `## Assumptions` in the functional spec, which you can correct at the approval gate.

## Q1. [Operations] How fresh should the health check's LM Studio status be?

Why it matters: the health endpoint is public (FR5.1), so anyone who can reach port 8080 can call it. If every call also calls LM Studio, a caller can keep LM Studio busy and slow real questions. The database check is cheap and always live.

- A. Probe LM Studio on every health call, with a 2-second timeout. Always current, but each call touches LM Studio.
- B. Cache the LM Studio result for 10 seconds and probe at most once per window. Status is at most 10 seconds old, and health calls cannot load LM Studio. (Recommended)
- C. Probe in the background every 15 seconds and have health only read the last result. Same protection as B, but a probe runs even when nobody asks.
- X. Other (please specify)

[Answer]: B

## Q2. [Security] How wide should the "no key needed" exemption for the API docs be?

Why it matters: the key filter matches exact paths only (ADR-006). Swagger UI is one page plus about a dozen static files (script, style, icons) and two small config endpoints. Every one of them must load without a key, or the page is blank (US4.4, AC4.4.1).

- A. List every exact path the pinned Swagger UI version loads. The strictest option. A test fails when an upgrade needs a new path, and you then add it by hand.
- B. Exempt `GET` and `HEAD` for everything under `/swagger-ui/` plus the exact path `/v3/api-docs` (and its Swagger config path). The plain-URI safety rules still apply, so `..`, `;` and `%` spellings still need the key. Survives upgrades. (Recommended)
- X. Other (please specify)

[Answer]: B

## Q3. [Security] What may the log say when an unexpected error happens?

Why it matters: logs must never contain document, chunk or question text (FR6.3). Library error messages sometimes echo the input: a JSON parse error can quote part of the request body, which is a question. The caller always gets a fixed message with no detail (FR6.4); this question is only about the log.

- A. Log the request ID, the exception class name and the top five stack frames (class, method, line), and never the exception message. You can find where it failed, and no text can leak. (Recommended)
- B. Log only the request ID and the exception class name, with no stack frames. Safest, but hard to debug.
- X. Other (please specify)

[Answer]: A

## Q4. [Team member] Should Swagger UI remember the API key between page loads?

Why it matters: Swagger UI can keep the key in the browser's local storage so it survives a reload (US4.4 asks that the key is entered once). Stored keys stay in that browser until someone clears them, which matters on a shared or borrowed machine.

- A. Do not remember it. You enter the key once per page load and it is gone when you reload or close the tab. (Recommended)
- B. Remember it in the browser, so it survives reloads. More convenient, but the key stays in browser storage.
- X. Other (please specify)

[Answer]: A
