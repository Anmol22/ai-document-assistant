# Logical Components: u5-evaluation

Inputs: `nfr-requirements/` (`security-requirements.md`, `tech-stack-decisions.md`), `nfr-design/security-design.md`, `functional-design/functional-spec.md` and `rules.md`, `inception/domain-design/components.md` (EvaluationRunner) and `contract-summary.md` (C1, C2).

The catalogue has one component here, EvaluationRunner. It is a separate Maven project in `evaluation/` with root package `dev.docassistant.evaluation`, split by feature. Its logical parts, with where each NFR pattern applies:

| Part | Package | Role | NFR patterns applied |
|---|---|---|---|
| `CaseFile`, `EvaluationCase`, `WarmUpQuestion` | `cases` | Load the committed case file and check the set's shape (BR20.1) | NFR3.8 |
| `SampleSet` | `samples` | The committed sample PDFs and their authored text | NFR2.8, NFR12.21 |
| `SampleTextCheck` | `samples` | Read each page's text, normalise whitespace, prove every fact phrase against its page (BR20.3) | NFR3.8 |
| `SampleGenerator` | `samples` | Write the sample PDFs the same way every time; started by hand, not by a run | NFR12.21, NFR2.8 |
| `ApiKey` | `client` | Hold the key, mask its text form | NFR7.19 |
| `ServiceClient` | `client` | The five C1 operations; redirects off; connect, request and body limits; sends the key and request ID; the only class that opens a connection | NFR2.7, NFR7.18, NFR12.19, NFR12.20, NFR8.23 |
| `LibrarySession` | `library` | Upload or reuse each sample, wait for ready, hold the entries, delete only `UploadedDocument` entries | NFR7.21, NFR12.23 |
| `QuestionRunner` | `run` | Ask the warm-up and the 25 cases one at a time; time each call | NFR1.15, NFR1.16, NFR8.23 |
| `CitationScorer` | `scoring` | Classify a response by BR22.2 and BR22.3 | NFR3.7, NFR9.3 |
| `Percentiles` | `scoring` | Nearest-rank p95, median and maximum | NFR1.15, NFR9.3 |
| `VerdictCalculator` | `scoring` | The three checks and the overall verdict (BR24.1 to BR24.4) | NFR4.1, NFR1.15 |
| `ReportPrinter` | `report` | Print the report from enumerations, numbers and ids only | NFR8.22 |
| `RunSettings`, `RunTag` | `run` | Read and check environment settings; make the eight-character run tag | NFR7.19, NFR11.2 |
| `EvaluationMain`, `TopLevelGuard` | `run` | Order of a run, cleanup on every ending, exit status `0`, `1` or `2`; one safe line on an unexpected error | NFR12.22 |
| Run scripts | `scripts/` | `evaluate.ps1` and `evaluate.sh`: key through the environment, build the jar, run it, pass on the status | NFR7.19, NFR7.20 |

## Order and boundaries

`EvaluationMain` calls, in order: `RunSettings`, `CaseFile`, `SampleTextCheck`, `ServiceClient` (preflight), `LibrarySession` (upload, wait), `QuestionRunner` (using `ServiceClient` and `CitationScorer`), `Percentiles`, `VerdictCalculator`, `LibrarySession` (cleanup), `ReportPrinter`. Only `ServiceClient` touches the network. Only `ReportPrinter` and `TopLevelGuard` write to the terminal. Nothing imports a service class.

## Failure domains

| Failure | Contained by | Effect |
|---|---|---|
| Bad case file or sample data | `CaseFile`, `SampleTextCheck` before any call | exit `2`, the service is untouched |
| Service down or key wrong | preflight in `ServiceClient` | exit `2`, nothing uploaded |
| One question fails | `QuestionRunner` records `ERROR` and carries on | counted in the verdict |
| Sample ingestion fails or never gets ready | `LibrarySession` | exit `2` after cleanup |
| Any unexpected error | `TopLevelGuard` | cleanup, one safe line, exit `2` |
| A delete fails | `LibrarySession` | listed in the report, verdict unchanged |

Blast radius: the runner can read the service's document list once, create up to five documents and delete the same ones. It cannot reach the database, LM Studio or any other host, and it holds the key only in memory.

## Shared resources

The service's document library and its LM Studio models are shared with the owner's own use. The runner's questions use the same chat model and so compete with any question the owner asks at the same time; the run is meant for a quiet machine, which the README (u6) says.

## Test seams

`ServiceClient` takes its base address, so tests point it at a fake service built from the JDK's own `HttpServer`. The clock used by `QuestionRunner` is passed in, so timing tests need no real waiting. `ReportPrinter` writes to a stream it is given, so tests capture output for the sentinel checks.
