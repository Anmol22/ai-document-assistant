# ADR 0008: The evaluation module

Status: accepted (u5-evaluation)

## Context

u5 adds an on-demand command that puts four public sample PDFs into the library, asks 25 fixed questions through the public API, checks every citation and every decline, works out the 95th percentile of the answer time and prints a pass or fail against NFR1, NFR3 and NFR4 (ADR-005). It needs live LM Studio and a quiet machine, so it must never run as part of `mvnw verify`. It changes nothing in the service.

## Decision

1. **A separate Maven project in `evaluation/`.** It has its own `pom.xml`, root package `dev.docassistant.evaluation`, and is built with the same wrapper: `mvnw -f evaluation/pom.xml verify`. The root `pom.xml` has no `<modules>` and must stay that way; `BuildSeparationTest` fails if one appears. Neither the `Dockerfile` (which copies only `.mvn`, `mvnw`, `pom.xml` and `src`) nor `.dockerignore` (which now lists `evaluation/`) let the module into the service image.
2. **Versions.** The module imports the Spring Boot 4.1.2 bill of materials for version numbers only, with no Spring runtime. Plugin versions match the root build (compiler 3.15.0, Surefire 3.5.6, JaCoCo 0.8.16, Spotless 3.11.0 with palantir-java-format 2.103.0). Maven Shade 3.6.2 builds the one runnable jar. JaCoCo enforces the same 80% line floor, with `EvaluationMain` (a one-line `main` that calls `System.exit`) as the only exclusion.
3. **PDFBox is pinned at 3.0.7.** The Spring Boot bill of materials does not manage PDFBox, so the module pins the version the service resolves (`mvnw dependency:tree` at the root shows `org.apache.pdfbox:pdfbox:3.0.7`). The page text the offline check reads is then extracted by the same library version the service uses.
4. **Deterministic sample PDFs.** `SampleGenerator` writes one page per authored text block with a fixed font and size, a fixed trailer document ID, no dates and no compression, so the bytes depend on neither the clock nor the zlib version. A test regenerates every sample and compares it with the committed PDF byte for byte. Stable bytes keep the service's content hash stable, so a repeat run finds an earlier upload as a duplicate.
5. **The scorer is tested first.** `CitationScorer`, `Percentiles` and `VerdictCalculator` decide whether a citation is right and whether the run passes. Their tests were written and shown failing before their code, as the team's Testing Posture requires for citation and page-mapping logic. Every other layer was implemented first and tested after.
6. **One deadline per call.** The JDK client's request timeout covers only the wait for the response headers. Each call therefore runs as one task whose deadline covers sending and the whole body read, which stops at 1 MiB; at the deadline the task is cancelled and the stream closed. Redirects are never followed.
7. **Request IDs.** Every call sends `X-Request-Id` as `eval-<tag>-<part>`: an eight-character hexadecimal tag chosen once per run, then the case id, `warmup`, `list`, `up<n>`, `st<n>` or `del<n>`. At most 24 characters from `A-Za-z0-9-`, so the service's `[A-Za-z0-9._-]{1,64}` rule always holds.
8. **Settings in whole seconds.** `READY_TIMEOUT` (default 600, at least 30) and `QUESTION_TIMEOUT` (default 90, at least 20).
9. **The module's `verify` has a gate.** `scripts/verify-unit.ps1` runs `mvnw -f evaluation/pom.xml verify` before its Docker steps. **The u6 release script must run the module's `verify` too**; it needs only a JDK. The evaluation command itself stays an owner-started step and is never an automatic gate.

## Consequences

- The service build and the evaluation build never meet, so a missing LM Studio can never fail `mvnw verify`.
- The owner runs `scripts/evaluate.ps1` before tagging a release and after any change of model or prompt.
- A PASS shows that the pipeline works on short, clean, authored text. It does not prove it copes with every real PDF.
- With 25 timings, p95 is the second slowest call, so one bad call can fail NFR1.

## Alternatives rejected

- **A root Maven module or a profile:** the default build would build the module unless a flag excluded it, one mistyped flag away from failing a build that has no LM Studio.
- **An on-demand JUnit test in the service:** it would run in `mvnw verify` by default and needs live models (ADR-005).
- **An admin endpoint in the service:** adds attack surface and does not measure the client path (ADR-005).
- **`curl` and `jq` scripts:** nothing could test the scorer or the nearest-rank arithmetic, and `jq` is not guaranteed on Windows.
- **Python:** a second toolchain in a Java-only repository for one command.
- **Third-party sample PDFs:** licence and confidential-content questions; authored text gives exact page numbers by construction.
