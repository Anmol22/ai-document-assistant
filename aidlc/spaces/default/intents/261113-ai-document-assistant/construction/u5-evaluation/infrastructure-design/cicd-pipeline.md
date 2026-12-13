# CI/CD Pipeline: u5-evaluation

Sources: `construction/u5-evaluation/nfr-design/security-design.md` and `logical-components.md`, `nfr-requirements/tech-stack-decisions.md`, `functional-design/functional-spec.md`, `inception/domain-design/components.md` (EvaluationRunner), `inception/contract-design/contract-summary.md`, ADR-005, and the team's Deployment and Testing Posture practices.

This Unit deploys nothing. There is no server, container, port or database change. It adds one build and one command to the owner's laptop. There is no CI server, so "pipeline" means the commands the owner runs.

## Two builds that never meet

| Build | Command | What it covers | Needs |
|---|---|---|---|
| Service build (unchanged) | `mvnw.cmd verify` at the repository root | the service only; the root `pom.xml` lists no modules, so `evaluation/` is never built or run here (AC5.3.3, BR25.1) | Docker Desktop for the integration tests |
| Evaluation module build | `mvnw.cmd -f evaluation/pom.xml verify` | the module's format check, compile, its own unit tests over a fake service, the offline data check of the sample PDFs and cases, the 80% coverage floor, and the single runnable jar | a JDK only: no Docker, no database, no LM Studio, no running service |

| Module build step | Content |
|---|---|
| Format check, compile | Spotless with palantir-java-format, the same plugin versions as the root build (NFR10.2) |
| Unit tests | `CitationScorer` table, `Percentiles` and `VerdictCalculator` boundaries (written first, NFR9.3); `ServiceClient` against a fake service built from the JDK's `HttpServer`: redirects off, each time limit including a stalled body, the 1 MiB cap, header and request ID forms; `LibrarySession`: reuse, delete only uploaded, lost upload response; `TopLevelGuard`: cleanup and exit `2` on an injected failure; `ReportPrinter` and sentinel checks for the key and for free text (NFR7.19, NFR8.22) |
| Data tests | `CaseFile` shape (BR20.1) and `SampleTextCheck` over the committed PDFs and case file (NFR3.8); regenerate each sample and compare bytes with the committed PDF (NFR12.21) |
| Build tests | Imports and dependencies show one HTTP client and no AI or cloud client (NFR2.7); no committed key (NFR7.20) |
| Coverage floor | JaCoCo, 80% lines, any exclusion listed in the module `pom.xml` (NFR9.2) |
| Package | one jar with its dependencies; never copied into the service image |

## The evaluation command

| Step | Detail |
|---|---|
| Start | `scripts/evaluate.ps1` (Windows) or `scripts/evaluate.sh`. It reads `API_KEY` from the environment or the uncommitted `.env`, builds the jar with the module's `package`, and starts it with the key in the process environment, never on the command line (NFR7.20) |
| Needs | the stack up (`docker compose up -d --build`) and LM Studio running with the chat and embedding models loaded. A quiet machine, because the run competes for the chat model |
| Settings | `BASE_URL`, `READY_TIMEOUT`, `QUESTION_TIMEOUT` passed through from the environment; defaults in the functional spec |
| Result | the report on the terminal; exit `0` pass, `1` fail, `2` could not run |
| Runs | before tagging a release, and after any change of chat model, embedding model or prompt (team Testing Posture). Never as part of `mvnw verify` |

## Release script and Construction Verification (u6 and this checkpoint)

| Item | Decision |
|---|---|
| Release script (u6 owns it) | Runs the service build, backup, deploy and smoke check as agreed. Whether it also runs the module's own `verify` and the evaluation command is u6's choice; the module's `verify` is safe to include since it needs only a JDK. The evaluation command needs live LM Studio and a running stack, so it is a separate, owner-started step (not an automatic gate of the script), as the Testing Posture says |
| This Unit's checkpoint | The recorded Construction Verification Command (`scripts/verify-unit.ps1`) proves the service. For this Unit the worthwhile end-to-end proof is the evaluation command itself against the live stack. Code Generation records whether `verify-unit.ps1` gains the module's `verify` and the evaluation command, and the owner is asked at the checkpoint before the live run |
| `.dockerignore` | Gains `evaluation/` in Code Generation. Until then the `Dockerfile` copies only `.mvn`, `mvnw`, `pom.xml` and `src`, so the image excludes the module either way |
| `.gitignore` | The module's `target/` is ignored like the root's |

## Rollback and promotion

Nothing is deployed, so there is nothing to roll back in a running system. A bad change to the module is undone by reverting its commit; the service and its data are unaffected. A leftover sample from an interrupted run is deleted from the library by hand (see the functional spec). There is one environment, the owner's laptop; the module has no promotion.

## Secrets

The key is never committed and never printed (security-design section 1). The run scripts read it exactly as the smoke scripts do. The module's tests use sentinel keys only.

## Not applicable

| Topic | Reason |
|---|---|
| Container image, registry, tags | The module ships no image (BR25.1) |
| Environments, blue/green, canary | One environment, no deployment |
| Feature flags | None |
| CI server | None exists (team Deployment practice); a later GitHub Actions job could run the module's `verify` safely because it needs only a JDK, and must never run the evaluation command |
