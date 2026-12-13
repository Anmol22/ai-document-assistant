> This file is kept up to date automatically while the stage runs.

## Interpretations
- 2026-11-28T12:46:00Z — Unit kind is library, so only security-requirements, tech-stack-decisions and traceability were produced; non-security NFR rows live in tech-stack-decisions.md.
- 2026-11-28T12:46:00Z — No questions were needed: every target is fixed by NFR1, NFR3, NFR4 and the functional design.

## Deviations
- 2026-11-28T12:46:00Z — Extended the owner's test-first rule from the service's citation logic to the evaluation scorer and the nearest-rank calculation (NFR9.3); flagged for the approval step.
- 2026-11-28T12:46:00Z — Added a runner-sent X-Request-Id (NFR8.23) beyond what BR22.4 says, so timed-out calls can be traced in the service log.

## Tradeoffs
- 2026-11-28T12:46:00Z — A separate Maven project outside the root build, rather than a root module with a profile, so the default `mvnw verify` cannot pick it up by mistake.

## Open questions
- 2026-11-28T12:47:00Z — Reviewer follow-ups (READY, iteration 1; reviewed files left unedited), to settle in NFR Design or Code Generation: (1) `.dockerignore` does not yet list `evaluation/`; adding it is a Code Generation change, not an existing fact; (2) PDFBox version is not managed by the Spring Boot bill of materials; the module pins the version the service resolves, with a check; (3) define the X-Request-Id form for calls without a case id (list, upload, status, delete, warm-up) within 1 to 64 characters of A-Za-z0-9._-; (4) give NFR1.16 a numeric overhead bound.
