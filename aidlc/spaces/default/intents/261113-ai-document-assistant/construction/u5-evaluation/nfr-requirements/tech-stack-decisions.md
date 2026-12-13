# Tech Stack Decisions: u5-evaluation

Sources: `inception/requirements-analysis/requirements.md` (FR9, NFR1, NFR3, NFR4, NFR9 to NFR12, the open-source constraint), `construction/u5-evaluation/functional-design/functional-spec.md` and `rules.md`, `inception/contract-design/contract-summary.md` (C1, C2), `inception/domain-design/decisions.md` (ADR-005), and the team's Testing Posture and Code Style.

This Unit adds one small Maven project to the repository and no runtime, no service and no container. All its libraries are open source.

## Decisions

| Area | Decision | Rationale |
|---|---|---|
| Where it lives | A separate Maven project in the folder `evaluation/` with its own `pom.xml`. The root `pom.xml` lists no `<modules>`, so `mvnw verify` at the root never builds, tests or runs it. The project is built with the same Maven Wrapper: `mvnw -f evaluation/pom.xml verify` | BR25.1, AC5.3.3, ADR-005. A project that the root build does not know about cannot be pulled into `mvnw verify` by a profile or a flag by mistake |
| Why not a root module or a Maven profile | Rejected. A root aggregator would build the module by default unless a profile excluded it, and the exclusion would be one mistyped flag away from failing the default build (no LM Studio there) | Same ADR-005 reasoning that rejected an on-demand JUnit test |
| Language and runtime | Java 21, the same as the service | One toolchain for the owner; no new runtime |
| Dependencies and versions | The module imports the Spring Boot 4.1.2 bill of materials for version numbers only. It has no Spring runtime, no web server and no application context | The same Jackson and test library versions as the service, with nothing running that could listen on a port (NFR7) |
| HTTP client | The JDK's built-in `java.net.http.HttpClient`, redirects switched off, a connect timeout and a timeout on every request | No new dependency. Redirects off is NFR7.18; timeouts are NFR12.19. A Spring client would pull the framework in for 5 calls |
| JSON | Jackson (Apache-2.0), at the version the Spring Boot bill of materials manages | The service already uses it; the answer and problem bodies are small and flat |
| PDF writing and reading | Apache PDFBox (Apache-2.0), the library behind the service's PDF reader. It writes the sample PDFs once, from authored text, and extracts the text of each page for the offline check (BR20.3) | The check then counts pages the same way the service does, and the page numbers are exact by construction. No other PDF library is added |
| Sample files | The authored text of each sample is committed as a text file beside the generated PDF. A small generator in the module writes every PDF the same way each time (no creation date, fixed fonts and metadata). Both the text and the PDFs are committed | Reviewable content (NFR2.8); identical bytes on every regeneration, so a sample's content hash is stable and a repeat run finds its earlier upload as a duplicate (NFR12.21) |
| Case file | One data file in a plain format that Jackson reads (JSON), committed with the module: 20 answerable and 5 unanswerable cases plus the warm-up question | BR20.1; data only, no code that builds questions |
| Tests | JUnit 5 and AssertJ, with the JDK's own `com.sun.net.httpserver.HttpServer` as the fake service. No Docker, no Testcontainers, no Spring test support, no network | The module's own tests must run anywhere, quickly, with nothing but a JDK (BR25.1) |
| Coverage and format | JaCoCo with an 80% line-coverage floor and Spotless with palantir-java-format, both enforced by the module's own `verify`, at the same plugin versions as the root build | NFR9.2, NFR10.2: the team's floor and style apply to every Java code we write, not only to the service |
| Packaging | The module's `package` produces one runnable jar (all dependencies inside). The jar is never copied into the service image | The Dockerfile copies only `.mvn`, `mvnw`, `pom.xml` and `src`, so `evaluation/` is outside the image already; the `.dockerignore` also lists it as a second guard (BR25.1) |
| How it is started | `scripts/evaluate.ps1` and its shell twin `scripts/evaluate.sh`, in the style of the smoke scripts: read `API_KEY` from the environment or the uncommitted `.env`, build the jar, run it, pass on the exit status. `BASE_URL`, `READY_TIMEOUT` and `QUESTION_TIMEOUT` are passed through from the environment | The owner already uses the smoke scripts this way (u1); `BASE_URL` and `API_KEY` have the same names, so one `.env` serves both. The release practice names this command (u6 documents it) |
| Exit status | `0` pass, `1` fail, `2` could not run (BR24.6), and also `2` for any unexpected crash (NFR12.22) | A release script (u6) can stop on a non-zero status |
| Package structure | One root package `dev.docassistant.evaluation`, split by feature: `cases`, `samples`, `client`, `scoring`, `report`, `run` | Team code style (package by feature) |

## Requirements this Unit carries

| ID | Requirement | Verified by |
|---|---|---|
| NFR1.15 | Each question is timed with a monotonic clock (not the wall clock) from just before the request is sent to the moment its whole response is read (BR23.1). p95, median and maximum use the nearest-rank rule (BR23.2). The limit comparison uses the unrounded value | Unit tests with known timings: 25 values give the 24th for p95, the 13th for the median, the 25th for the maximum; a value of 15.004 s fails NFR1 although it prints as `15.00`; a ties and ordering case |
| NFR1.16 | Nothing slow runs inside the timed window: response parsing, scoring and printing happen after the clock stops, so the runner does not add to the figure NFR1 judges | Test against a fake service that answers after a fixed delay: the measured time is the delay plus a small, bounded overhead, and a scorer made artificially slow does not change it |
| NFR3.7 | An answerable case is scored by exactly BR22.2 and an unanswerable one by BR22.3, for every combination: matching document and page, matching plus a neighbouring page of the same document, matching plus another document, wrong page only, another document only, no citation, declined, error, timeout and unreadable body, with unknown response fields present | Table-driven unit tests, one row per combination |
| NFR3.8 | The offline data check (BR20.3) runs in the module's own tests over the committed PDFs and case file, so a wrong expected page, a fact phrase on two pages or an answerable unanswerable case fails the module's build before any run. The check reads PDF text with whitespace and line breaks normalised to single spaces before matching | Test over the real committed data; a test over a deliberately broken copy of each kind of mistake |
| NFR4.1 | The answered-rate check counts `MATCHED` and `WRONG_CITATION` answerable cases as answered, and `DECLINED` and `ERROR` as not answered. The threshold is 18 of 20 and a count of exactly 18 passes (BR24.3) | Boundary tests at 17, 18 and 19, and a test where wrong citations alone push the count over the line |
| NFR9.2 | The module's own `verify` fails below 80% line coverage, with any exclusion listed in the module's `pom.xml` (team Testing Posture) | The module's build |
| NFR9.3 | The citation scorer and the nearest-rank calculation are written test-first: their tests exist and fail before their code does. The remaining layers are implemented first and tested after, as the Testing Contract says | Code Generation plan order; the stage's code summary records it. (The Testing Contract names citation and page-mapping logic of the service. The owner's reason, that tests written after the code approve whatever the code does, applies equally to the scorer that decides pass or fail, so this design extends it there. Say at the approval step if you disagree.) |
| NFR10.2 | The module passes Spotless with palantir-java-format, and is packaged by feature | The module's build |
| NFR11.2 | Pointing the runner at another host needs only `BASE_URL` and `API_KEY` to change, with no code change (it checks nothing about the host except that the address is a valid `http` or `https` address) | Test with a fake service on a non-default port and host name; a malformed address ends in `could not run` |
| NFR12.19 | Every call the runner makes has a time limit: 5 seconds to connect, 30 seconds for an upload, a status check, a list or a delete, and `QUESTION_TIMEOUT` for a question. The wait for all samples is limited by `READY_TIMEOUT` (BR21.4). A timeout is recorded as an error or a stop, never waited on again | Test with a fake service that stalls each kind of call in turn |
| NFR12.20 | The runner reads at most 1 MiB of any response body. A longer body, a body that is not valid JSON, or a body missing `answered` is `UNREADABLE_RESPONSE` and ends only that call | Test with an oversized body, a truncated body and a body of the wrong shape |
| NFR12.21 | The sample PDFs are generated identically on every run of the generator, so their bytes, and therefore the service's content hash, never change unless the authored text does (Q4: a repeat run finds the earlier upload as a duplicate) | Test that generates every sample twice and compares bytes, and that compares the committed PDFs with a fresh generation |
| NFR12.22 | An unexpected error in the runner (a bug, a full disk, an unexpected exception) still attempts the cleanup of uploaded samples (BR21.6), prints one line with the exception class and the step it happened in, and exits with `2`. It never prints the exception's message or a stack trace, since those can carry request text | Test that injects a failure at each step and checks cleanup, exit status and output |
| NFR12.23 | If an upload response is lost (a timeout after the request was sent), the sample may still exist in the service. The runner treats it as a stop, and the next run finds the sample by the `409` duplicate answer and reuses it. The run does not guess an id | Test with a fake service that accepts an upload and then stalls its answer: the run stops with exit `2`, and a second run against the same fake reuses the sample |

## Libraries added

| Library | Licence | Used for | In the service? |
|---|---|---|---|
| Apache PDFBox | Apache-2.0 | writing sample PDFs, reading page text for BR20.3 | already present through the service's PDF reader; in the module on its own |
| Jackson | Apache-2.0 | reading and writing small JSON bodies | already present |
| JUnit 5, AssertJ | EPL-2.0, Apache-2.0 | the module's own tests | already present (test scope) |
| JaCoCo, Spotless, Maven Shade | EPL-2.0, Apache-2.0 | coverage, format, one runnable jar | JaCoCo and Spotless already in the root build; Shade is new and used only in the module |

No library is added to the service. The service's `pom.xml` and image are unchanged by this Unit.

## Alternatives considered

- **A script that calls the API with `curl` and `jq`.** Simple, but nothing could test the scorer or the nearest-rank arithmetic, and `jq` is not guaranteed on the owner's Windows laptop. Rejected; the scoring rules are the heart of the Unit.
- **Python.** Convenient for scripting, but it adds a second toolchain to a Java-only repository for one command. Rejected.
- **An admin endpoint in the service.** Rejected in ADR-005: it adds attack surface and does not measure the client path.

## Open points for later stages

- The release script (u6) decides whether to run the module's own tests as part of the release. The module's `verify` does not need the service, so it is safe to include.
- A short ADR for the module (its place outside the root build) is written in Code Generation, next to the existing ADRs.
