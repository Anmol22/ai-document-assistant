# Units Generation Questions

Inputs: `inception/domain-design/components.md`, `inception/domain-design/decisions.md`, `inception/requirements-analysis/requirements.md`, `inception/user-stories/stories.md`.

## Proposed decomposition

The walking skeleton is on (team practice), so the first Unit is the smallest working end-to-end slice.

| Unit | Kind | What it delivers | Stories | Depends on |
|---|---|---|---|---|
| U1 `u1-skeleton` | service | Project scaffold (Maven Wrapper, Spotless, JaCoCo, ArchUnit), Compose with pgvector, schema migrations, ModelGateway with allow-list and timeouts, a minimal upload → background ingestion → ready path, KnowledgeIndex with the dimension check, basic answering with citations, and the smoke script | US1.1, US2.1, US2.2, US4.2, US4.3, US5.6 | none |
| U2 `u2-grounded-answering` | service | Relevance threshold and not-found, citation validation, scoped questions with iterative scans, empty library, validation errors, prompt-injection defence, LM-down handling | US1.2–US1.8 | U1 |
| U3 `u3-ingestion-lifecycle` | service | Upload validation (type, empty, size), duplicates, no-text, unreadable PDFs, embedding retries, restart recovery | US2.3–US2.9 | U1 |
| U4 `u4-library-management` | service | List, delete with chunks, cancel during processing | US3.1–US3.3 | U1 |
| U5 `u5-access-operations` | service | API key filter and exemptions, Swagger UI, health, request IDs and log-safety, central error codes | US4.1, US4.4, US5.1, US5.2 | U1 |
| U6 `u6-evaluation` | library | Separate on-demand evaluation module, sample PDFs and the ~25-question set | US5.3 | U2 |
| U7 `u7-release-docs` | packaging | Release script (verify → backup → deploy → smoke), `.env.example`, README with ADRs | US5.4, US5.5 | U2, U3, U4, U5, U6 |

## Q1. [Architect] How is the system deployed?

Why it matters: this sets how many runnable pieces exist and how Units relate to them.

A. One Spring Boot service (a modular monolith, one package per component) plus the separate on-demand evaluation module. All service Units add to the same deployable (recommended)
B. Separate services, for example ingestion and answering deployed independently
C. Not yet decided
D. Not applicable
X. Other (please specify)

[Answer]: A. One Spring Boot service as a modular monolith, one package per component, with the evaluation module separate. As recommended.
**Mode:** chat

## Q2. [Architect] Is the Unit breakdown above the right size?

A. Yes, the 7 feature-slice Units above (recommended)
B. Coarser: 3 Units (skeleton; all remaining features; evaluation and release)
C. Finer: split U2 and U3 further
D. Not yet decided
X. Other (please specify)

[Answer]: X. Six units. Fold U4 (library management: list, delete, cancel) into U3, so document deletion and cancel-during-processing sit with the ingestion lifecycle they depend on.
**Mode:** chat

## Q3. [Delivery lead] After the skeleton, may Units with no dependency between them be built side by side?

Why it matters: U2, U3, U4 and U5 depend only on U1. Building them in parallel means each is built in its own copy of the project and merged separately. This is faster, but you would review several at once.

A. Allow parallel building where the dependency graph permits; the build order itself is chosen later in Delivery Planning
B. Strictly one Unit at a time
C. Not yet decided
D. Not applicable
X. Other (please specify)

[Answer]: B. Strictly one at a time. U2–U5 share core classes (DocumentLibrary, ModelGateway, config), so separate copies would collide on merge; and it's a solo build. Delivery Planning picks the order.
**Mode:** chat

## Consolidated Summary Confirmation

Does this all look correct before I generate the artifact?

- Deployment: one Spring Boot service as a modular monolith, one package per component, plus the separate on-demand evaluation module.
- Six Units:
  - U1 `u1-skeleton` (service): the end-to-end slice. US1.1, US2.1, US2.2, US4.2, US4.3, US5.6. No dependencies.
  - U2 `u2-grounded-answering` (service): US1.2–US1.8. Depends on U1.
  - U3 `u3-ingestion-lifecycle` (service): upload validation, duplicates, failure reasons, retries, restart recovery, plus the folded-in library management (list, delete, cancel during processing). US2.3–US2.9, US3.1–US3.3. Depends on U1.
  - U4 `u4-access-operations` (service): US4.1, US4.4, US5.1, US5.2. Depends on U1.
  - U5 `u5-evaluation` (library: the on-demand module): US5.3. Depends on U2.
  - U6 `u6-release-docs` (packaging): US5.4, US5.5. Depends on U2, U3, U4, U5.
- The dependency graph stays honest: U2, U3 and U4 depend only on U1. Construction builds strictly one Unit at a time, because they share core classes and it's a solo build. Delivery Planning picks the order.

- Looks correct
- Request changes

[Answer]: Looks correct
