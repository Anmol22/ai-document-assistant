# Team-Level Rules

> This team's affirmed practices and corrections. Loaded after `org.md` as
> strict-additive guidance.
> Populated by the practices-discovery affirmation gate. Edit at the gate,
> not directly.

## Way of Working

We are one developer-owner working with AI-DLC. The project folder is not a git repository yet, so we run `git init` with `main` as the default branch before the first Bolt. AI-DLC's Construction worktrees need a git repository to branch from.

- **Integration branch**: main
- **Branching**: trunk-based development. Each Bolt runs on a short-lived branch cut from `main` and is squash-merged back into `main` as one commit named by the Bolt slug. We keep no `develop` or release branches.
- **Commits**: Conventional Commits (`feat:`, `fix:`, `test:`, `docs:`, `build:`, `chore:`), so the history and release notes stay readable.
- **Review**: the owner reviews each Bolt at its AI-DLC checkpoint before the squash-merge.
- **Remote**: we add a private GitHub remote early, as a backup, and push `main` after each merge. We make the repository public later, for the LinkedIn write-up, so nothing confidential ever goes into the history (see the discovered rules).
- **Merge rule**: nothing is merged into `main` unless the local build (`mvnw verify`) passes.

## Walking Skeleton

The walking skeleton is on. We build a thin end-to-end slice first.

- The first Unit is backlog item IB-01: upload one text-based PDF, extract text per page, chunk it, embed it through LM Studio, store it in PostgreSQL with pgvector, ask one question and get an answer that cites the correct document and page.
- We verify it against LIVE LM Studio, not a fake. The integration points are what break first: Docker reaching LM Studio on the host, and the embedding model's dimension matching the pgvector column. A mocked slice would hide exactly those failures.
- **Construction Verification Command**: start the stack with `docker compose up -d --build`, then run the committed smoke script (`scripts/smoke.ps1`, with a `scripts/smoke.sh` twin). The script uploads a public sample PDF, waits until its status is `ready`, asks one known question and checks that the answer cites the expected document and page. LM Studio must already be running on the host with the chosen chat and embedding models loaded.
- Later Units start only after the owner approves the working skeleton.

## Testing Posture

Tests are part of every Bolt, not a separate step at the end.

- **Methodology**: custom
- **Ordering**: Tests are written before implementation for the citation and page-mapping logic; for every other layer, implement the layer, then write and run its tests.
- **Methodology evidence**: the owner chose test-first for citation and page mapping because tests written straight after the agent's own code tend to approve whatever the code does, bugs included. Citation correctness is the product's core promise, so its expected behaviour is pinned down before the code exists. Elsewhere, test-after keeps the pace up.
- **Build tool**: Maven with the Maven Wrapper committed (`mvnw` / `mvnw.cmd`), so the build runs without a separate Maven install.
- **Unit tests**: JUnit 5, Mockito and AssertJ. LM Studio is replaced by fakes in unit tests (test doubles of the chat and embedding models, or a stubbed HTTP server), so unit tests never need LM Studio running.
- **Integration tests**: Testcontainers with the `pgvector/pgvector` PostgreSQL image for the repository and vector-search layer. They need Docker Desktop running and nothing else.
- **Coverage floor**: JaCoCo enforces an 80% line-coverage floor in the build, so falling below it fails `mvnw verify`. Any exclusion (for example the Spring Boot main class) is listed in the POM.
- **Verify command**: `mvnw.cmd verify` on Windows (`./mvnw verify` elsewhere) runs the formatting check, compile, unit tests, integration tests and the coverage check. With no CI server, this local build stands in for "CI execution before merge".
- **Evaluation set** (backlog IB-07): the roughly 20 answerable and 5 unanswerable questions run against the live stack and live LM Studio. It is a separate command, not part of the verify command and not a coverage gate, because its result depends on the loaded model. We run it before tagging a release and after any model or prompt change.
- **Test data**: only public sample PDFs are committed. Confidential documents never enter the repository or the test suite.
- Every test covers the happy path and at least two error or edge cases. Tests that pass regardless of the implementation are not accepted.

## Guard Policy

<!-- Affirmed by the team. Mode: strict, relaxed, or off. Strict here holds for every intent, whatever one person asks in chat; relaxed or off here applies to every intent whose policy came from its scope, unless project.md or the person sets another; changing this line changes it. A section under the retired Change Control heading, written by an earlier release, is still read. -->

## Deployment

There is no CI server and no staging environment. v1 runs only on the owner's Windows laptop, so the framework default (deploy on merge to staging, manual approval for production) does not apply. The local build stands in for CI.

- **Target**: Docker Compose on the laptop: the Spring Boot service container and a PostgreSQL+pgvector container with a named data volume. LM Studio runs on the host, outside Docker, and the service reaches it through configuration (for example `host.docker.internal`).
- **One release script**: ONE committed script runs, in this order, the build and verify (`mvnw verify`), a database backup (`pg_dump`), the deploy (`docker compose up -d --build`) and the smoke check. Each step stops the script on failure, so no step can be skipped or forgotten. A deploy is always the owner's explicit action.
- **Smoke check**: the health endpoint reports the database and LM Studio as up, and the smoke script answers one known question with the correct citation. A deploy is not done until the smoke check passes.
- **Versioning**: versions are git tags on `main` (semantic versions from `v0.1.0`). The service image is tagged with the version, never only `latest`, so the previous image stays available.
- **Database changes**: versioned migrations, forward-only. The release script's backup runs before every deploy, so a rollback that needs the old schema restores that dump.
- **Rollback**: point Compose back at the previous image tag, restore the backup if the schema changed, and run the smoke check again.
- **Configuration and secrets**: every setting lives in an uncommitted `.env` file. A committed `.env.example` documents every setting with placeholder values only.
- **Later (optional)**: GitHub Actions running the verify command once the remote exists. It would gate quality only: it cannot reach LM Studio or the laptop, so it never deploys and never runs the evaluation set.

## Code Style

We defer to the tool configuration committed in the repository. Agents read that configuration before suggesting style changes.

- **Formatter**: Spotless with palantir-java-format (4-space indents, better lambda formatting). `spotless:check` runs in the build and fails it on unformatted code; `spotless:apply` fixes it.
- **Static checks**: no Checkstyle. javac warnings plus the formatter.
- **Naming**: idiomatic Java. `PascalCase` types, `camelCase` methods and fields, `UPPER_SNAKE_CASE` constants, lowercase package names under one root package.
- **Structure**: package by feature (for example `ingestion`, `retrieval`, `answering`, `documents`, `security`) rather than by technical layer, so each Unit's code sits together.
- **Spring conventions**: constructor injection only, Java records for request and response bodies, typed `@ConfigurationProperties` for all settings, and one central exception handler that maps errors to clear JSON responses.
- **Logging**: SLF4J with request IDs, timings and chunk IDs. Never document text, chunk text or question text (see the discovered rules).
## Forbidden

<!-- Team-specific forbidden patterns -->

## Mandated

<!-- Team-specific mandates -->

## Corrections

<!-- Self-learning loop appends here. -->
