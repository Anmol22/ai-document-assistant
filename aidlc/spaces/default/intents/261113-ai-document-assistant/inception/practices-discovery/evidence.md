# Practices Discovery Evidence: AI Document Assistant

## Participants

| Participant | Role in this run | Contribution file |
|---|---|---|
| aidlc-pipeline-deploy-agent | Lead: draft (Step 2) and integration (Step 5) | n/a (owns the four declared artifacts) |
| Support agents | Not dispatched: the collaborators switch is off, so the lead worked alone | None |
| Owner | Answered the interview (Q1 to Q6) and confirmed the consolidated summary ("Looks correct") | `practices-discovery-questions.md` |

## What Was Inspected

| Source | What it gave | Notes |
|---|---|---|
| `aidlc/spaces/default/memory/org.md`: Way of Working, Walking Skeleton, Testing Posture, Deployment, Code Style | Framework default practices, used as suggested defaults only | Greenfield source per the stage file, Step 2 |
| `aidlc/spaces/default/memory/team.md` | All five sections empty | No re-run baseline |
| `aidlc/spaces/default/memory/project.md` | All sections empty | No project-level practices |
| `aidlc/spaces/default/intents/261113-ai-document-assistant/aidlc-state.md` | Project type Greenfield, scope `mvp`, Test Strategy Standard, Construction Checkpoints enabled, Construction Iteration unit-major | |
| `.claude/scopes/aidlc-mvp.md` | `skeleton: on` | Walking skeleton applies |
| `ideation/intent-capture/intent-statement.md` | Confidentiality need (no third-party LLM API), deliverables, v1 boundary | |
| `ideation/feasibility/constraint-register.md` | C-01, C-03, C-10 to C-17, C-20 to C-22, C-30 to C-34 | |
| `ideation/scope-definition/scope-document.md` | Risk-first sequencing, logging rule (Q4), evaluation set (Q3), public sample PDFs assumption | |
| `ideation/scope-definition/intent-backlog.md` | IB-01 to IB-09 build order; unit tests written with each item; 80% floor noted; API key never committed (IB-05) | |
| Owner interview | Q1 to Q6 answers and the confirmed Consolidated Summary Confirmation | `practices-discovery-questions.md`; authoritative |
| Git history | None | The project folder is not a git repository |
| CI or deployment configuration | None | No `.github/`, no pipeline files, no Dockerfile or Compose file yet |
| Source code, build files, linter or formatter configuration | None | Greenfield: no code yet |

## What Was Inferred

The Step 2 draft proposed defaults from `org.md` and the ideation artifacts (trunk-based squash merges, walking skeleton on IB-01, test-after, manual Compose deploy, Spotless with google-java-format). The interview settled every area; the decisions below replace those proposals.

## Interview Decisions

| Question | Decision | Owner's reason |
|---|---|---|
| Q1. Merging | A, with a change: trunk-based, one squash commit per Bolt on `main`, Conventional Commits. A private GitHub remote is added early as a backup and made public later for the LinkedIn write-up. | Squash commits suit a solo build; the remote protects the work early. |
| Q2. Walking skeleton | A: on. The first Unit is the end-to-end slice IB-01, verified against live LM Studio with Docker Compose up plus the smoke script. | The integration points break first: Docker reaching LM Studio on the host, and the embedding dimension matching the pgvector column. |
| Q3. Testing | C, mixed (`custom`): tests first for the citation and page-mapping logic, test-after elsewhere. Maven Wrapper, JUnit 5, Mockito, AssertJ, Testcontainers with pgvector, LM Studio faked in unit tests, JaCoCo 80% line floor in the build. Evaluation set is a separate command. Stay on Maven. | Tests the agent writes straight after its own code tend to approve whatever the code does, bugs included. |
| Q4. Deployment | C, with A's practices: one script runs build/verify, database backup, deploy (`docker compose up -d --build`) and smoke check in order. Git tags for versions, forward-only migrations, uncommitted `.env`, committed `.env.example`. Rollback to the previous image tag. GitHub Actions optional later. | Putting every step, backup included, in one script means nothing gets skipped; `.env.example` writes the settings down. |
| Q5. Formatting | B: Spotless with palantir-java-format, checked in the build. No Checkstyle. | The owner left the choice of formatter to the agent ("pick whichever you like"). The agent chose palantir-java-format on that explicit instruction, for its 4-space indents and better lambda formatting. |
| Q6. Rules | B, plus one more: the four drafted rules, plus "require the API key on every endpoint except health" and "keep host-specific settings in external configuration", plus a startup guard on the LM Studio base URLs. | Spring AI's OpenAI client falls back to OpenAI's cloud address when no base URL is set, so the app must refuse to start unless it points at local LM Studio. |

The owner confirmed the Consolidated Summary Confirmation with "Looks correct".

## Sources of the Discovered Rules

| Rule | Source |
|---|---|
| ALWAYS use open-source components only (LM Studio and open-weight models excepted) | Constraint register C-30 (Feasibility Q6); confirmed in interview Q6 |
| ALWAYS require the API key on every endpoint except health | Constraint register C-03; promoted by the owner in interview Q6 (option B) |
| ALWAYS keep host-specific settings in external configuration | Constraint register C-16; promoted by the owner in interview Q6 (option B) |
| ALWAYS fail startup unless both LM Studio base URLs are explicitly set and point at an allowed local host | Owner's addition in interview Q6; allow-list wording confirmed in the Consolidated Summary Confirmation |
| NEVER send document text, chunks, embedding inputs or questions to a third-party or cloud AI API, including as a fallback | Constraint register C-01 (Intent Q2; Feasibility Q3); fallback clause from interview Q6 |
| NEVER log document, chunk or question text | Scope document, Operations row (scope Q4); backlog IB-06; confirmed in interview Q6 |
| NEVER commit the API key or other secrets | Backlog IB-05; feasibility risk R7; confirmed in interview Q6 |

## Unresolved Uncertainty

- Git is not initialised yet. `git init` with `main` must happen before the first Bolt, because AI-DLC's Construction worktrees need a repository.
- No remote exists yet. The private GitHub remote is still to be created.
- The walking-skeleton verification runs against live LM Studio, so it needs the owner's machine with LM Studio running and the chosen models loaded. It cannot run unattended, and its pass also depends on the model's answer quality (risk R1).
- Testcontainers needs Docker Desktop running on the laptop; assumed available because the delivery is a Docker setup (C-34).
