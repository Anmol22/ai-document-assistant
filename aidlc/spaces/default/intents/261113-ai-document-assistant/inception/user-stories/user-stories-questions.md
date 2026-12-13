# User Stories Plan and Questions

Input: `inception/requirements-analysis/requirements.md`.

## Story Plan (proposed)

- **Personas:** derived from the confirmed customer (one internal team sharing a library) and the owner who runs the service.
- **Format:** "As a [persona], I want [goal], so that [benefit]". Stories follow INVEST, with Given/When/Then acceptance criteria. IDs are `US{group}.{seq}` and `AC{group}.{seq}.{n}`.
- **Priority:** MoSCoW. Every v1 requirement is a Must (scope document), so stories inherit Must unless noted.
- **Breakdown:** set by Q2.

## Q1. [Product owner] Who are the personas?

Why it matters: stories are written from each persona's point of view, and the acceptance criteria follow what each one needs.

A. Two: a Team Member, who asks questions and uploads or deletes documents, and the Owner/Operator (you), who configures, deploys, monitors and evaluates the service
B. Three: Team Member (asks only), Library Curator (uploads and deletes), and Owner/Operator
C. One: Team Member only; operator concerns stay as requirements without stories
D. Not yet decided
X. Other (please specify)

[Answer]: A. Personas: two. A Team Member who asks, uploads and deletes, plus me as Owner/Operator. v1 has no per-user accounts and one shared API key, so a separate Library Curator role couldn't be enforced.
**Mode:** chat

## Q2. [Product owner] How should the stories be grouped?

A. By user workflow, matching the backlog: Ask and cite, Upload and processing, Library management, Access and safety, Operate and evaluate (recommended)
B. By persona
C. By technical component (ingestion, retrieval, answering, ...)
D. Not yet decided
X. Other (please specify)

[Answer]: A. By workflow, matching the backlog.
**Mode:** chat

## Q3. [Product owner] How fine-grained should the stories be?

Why it matters: smaller stories are easier to test and plan, but more numerous.

A. One story per user-visible behaviour, so error and edge cases such as duplicate upload or a PDF with no text get their own stories; about 20–25 stories (recommended)
B. Coarse: one story per workflow, with edge cases folded in as acceptance criteria; about 8–10 stories
C. Not yet decided
D. Not applicable
X. Other (please specify)

[Answer]: A. One story per user-visible behaviour, so edge cases like duplicate uploads, PDFs with no text and unanswerable questions each get their own story and acceptance criteria.
**Mode:** chat

## Consolidated Summary Confirmation

Does this all look correct before I generate the artifact?

- Personas: two. A Team Member who asks, uploads and deletes, and you as Owner/Operator. There is no separate curator, because one shared API key couldn't enforce it.
- Grouping by workflow, matching the backlog: Ask and cite, Upload and processing, Library management, Access and safety, Operate and evaluate.
- Granularity: one story per user-visible behaviour (about 20–25). Edge cases such as duplicate uploads, PDFs with no text and unanswerable questions get their own stories with Given/When/Then acceptance criteria.
- All stories are Must for v1, inherited from the scope.

- Looks correct
- Request changes

[Answer]: Looks correct
