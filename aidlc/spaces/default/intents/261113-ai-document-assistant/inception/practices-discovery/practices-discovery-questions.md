# Practices Discovery Questions

Greenfield project, so the suggested answers come from the framework defaults, tailored by the release engineer's draft in `team-practices.md` and `discovered-rules.md`.

## Q1. [Developer] How should finished work merge into `main`?

Why it matters: each piece of Construction work is built on its own branch and merged back. The folder isn't a git repository yet, so `git init` is needed before Construction either way.

A. Trunk-based: one squash commit per piece of work on `main`, Conventional Commit messages, no remote until later (recommended)
B. Trunk-based, with merge commits that keep each piece's individual commits
C. Longer-lived feature branches (GitHub Flow)
D. Not yet decided
X. Other (please specify)

[Answer]: A, with a change: Trunk-based with squash commits is right for a solo build. I'd add a private GitHub remote early as a backup, though, and make it public when you do the LinkedIn write-up.
**Mode:** chat

## Q2. [Developer] Build a thin end-to-end slice first? A walking skeleton is a minimal version that runs the whole way through, built first to prove the pieces connect before the real features go in.

A. Yes: the first piece is the end-to-end slice (backlog IB-01), verified by starting Docker Compose and running a smoke script against your live LM Studio: upload a public sample PDF, wait until ready, ask one known question, check the cited document and page (recommended)
B. Yes, but verified only by automated tests with LM Studio replaced by a fake
C. No
D. Not yet decided
X. Other (please specify)

[Answer]: A. Yes, and test it against live LM Studio. The connections between the pieces are what break first, like Docker reaching LM Studio on the host, or embedding sizes not matching the pgvector column.
**Mode:** chat

## Q3. [Quality engineer] When are tests written, and with which tools?

Why it matters: the mvp plan requires at least 80% line coverage.

A. Tests written right after each layer is implemented (test-after): Maven Wrapper, JUnit 5, Mockito, AssertJ, Testcontainers with the pgvector image, LM Studio faked in unit tests, JaCoCo enforcing 80% line coverage in the build (recommended)
B. Test-driven development (tests first) with the same tools
C. Mixed: test-first for retrieval and citation logic, test-after elsewhere
D. Same as A, but with Gradle instead of Maven
X. Other (please specify)

[Answer]: C. Fine, but write the tests first for the citation and page-mapping logic. When the agent writes tests straight after its own code, they tend to approve whatever the code does, bugs included. Stay on Maven.
**Mode:** chat

## Q4. [Release engineer] How does a new version reach your laptop, given there is no CI server or staging environment?

Why it matters: the framework default ("deploy on merge to staging", CI before merge) doesn't fit a single-laptop deployment, so the local build stands in for CI.

A. Manual: run the full local build (`mvnw verify`) and, if it passes, `docker compose up -d --build`, then the smoke check. Versions as git tags, database changes as forward-only migrations with a backup first, settings in an uncommitted `.env` (recommended)
B. Same as A, plus GitHub Actions running the build once a remote exists
C. One script that runs build, deploy and smoke check in sequence
D. Not yet decided
X. Other (please specify)

[Answer]: C, with A's practices. Yes, but put all the steps, backup included, in one script so nothing gets skipped. Also commit a .env.example file so the settings are written down.
**Mode:** chat

## Q5. [Developer] Which code formatting is enforced?

A. Spotless with google-java-format, checked in the build (recommended)
B. Spotless with palantir-java-format
C. A, plus Checkstyle
D. No enforced formatter
X. Other (please specify)

[Answer]: B. Spotless with palantir-java-format, checked in the build; no Checkstyle. (The owner said: "Spotless, yes. Google's style uses 2-space indents, while Palantir's uses 4 spaces and handles lambdas better, so pick whichever you like. Skip Checkstyle." Palantir was chosen on that instruction for its 4-space indents and lambda handling.)
**Mode:** chat

## Q6. [Security engineer] Which hard constraints become permanent project rules?

Drafted rules:
- ALWAYS use open-source components only, with LM Studio and open-weight models as the accepted exceptions
- NEVER send document text, chunks, embedding inputs or questions to a third-party or cloud AI API
- NEVER log document, chunk or question text
- NEVER commit the API key or other secrets

A. Confirm these four exactly as written (recommended)
B. These four, plus "ALWAYS require the API key on every endpoint except health" and "ALWAYS keep host-specific settings in external configuration"
C. Change the wording (please say how)
D. None of these as permanent rules
X. Other (please specify)

[Answer]: B, plus one more. Confirm all of them. One catch: if the app talks to LM Studio through Spring AI's OpenAI client, that client falls back to OpenAI's cloud address when no base URL is set. So have the app refuse to start unless it points at your local LM Studio.
**Mode:** chat

## Consolidated Summary Confirmation

Does this all look correct before I generate the artifact?

- Merging: trunk-based, one squash commit per piece of work on `main`, Conventional Commit messages. Add a private GitHub remote early as a backup, and make it public later for the LinkedIn write-up.
- Walking skeleton: yes. The first piece is the end-to-end slice, verified against live LM Studio (Compose up plus a smoke script), because the connections break first: Docker reaching LM Studio on the host, and embedding sizes matching the pgvector column.
- Testing: mixed. Tests are written first for the citation and page-mapping logic, and right after each layer elsewhere. Maven Wrapper, JUnit 5, Mockito, AssertJ, Testcontainers with pgvector, JaCoCo with an 80% line floor.
- Deployment: one script runs build, backup, deploy and smoke check in order, so nothing is skipped. Versions are git tags, migrations are forward-only, settings live in an uncommitted `.env`, and a committed `.env.example` documents them.
- Formatting: Spotless with palantir-java-format (my pick, on your say-so: 4-space indents and better lambda handling), checked in the build. No Checkstyle.
- Permanent rules, all confirmed: open-source only (except LM Studio and open-weight models); never send document text, chunks, embedding inputs or questions to a cloud AI API; never log document, chunk or question text; never commit the API key or secrets; always require the API key on every endpoint except health; always keep host settings in external configuration.
- New rule: the app refuses to start unless both the chat and embedding base URLs are explicitly set and point at a local LM Studio host. By default that means localhost, 127.0.0.1 or host.docker.internal, extendable by configuration for the later shared host. It must never fall back to OpenAI's cloud address.

- Looks correct
- Request changes

[Answer]: Looks correct
