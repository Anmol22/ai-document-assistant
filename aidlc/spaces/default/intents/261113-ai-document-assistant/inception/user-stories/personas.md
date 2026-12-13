# Personas

Sources: `inception/requirements-analysis/requirements.md` (intent analysis, FR5 access model), the intent statement (customer) and `user-stories-questions.md` Q1.

## P1. Team Member

| Field | Description |
|---|---|
| Role | A member of the internal team who shares the document library |
| Goals | Find answers in long confidential PDFs quickly; trust each answer by checking its cited document and page; keep the shared library current by uploading new PDFs and deleting outdated ones |
| Pain points | Hunting through hundreds of pages by hand; unable to use cloud AI tools because the documents are confidential; an answer without a source can't be trusted |
| Context | Uses the REST API directly or through the Swagger UI page, with the team's shared API key. There is no personal account, and every team member has the same rights |
| Priority | Primary. The product exists to serve this persona |

## P2. Owner/Operator

| Field | Description |
|---|---|
| Role | The project's developer and owner, who runs the service on their laptop (later on a shared host) |
| Goals | Run the service safely, with nothing confidential leaving the machine; deploy and roll back without missed steps; prove answer quality and latency with the evaluation set; diagnose problems without logs exposing document content |
| Pain points | Misconfiguration that silently sends data to a cloud API; integration breakages (Docker to LM Studio, embedding dimensions); long ingestions failing halfway |
| Context | Works with `.env` configuration, Docker Compose, LM Studio, the release and smoke scripts, logs and the health endpoint |
| Priority | Secondary. Enables the Team Member's experience and protects confidentiality |

## Relationships

- The Owner/Operator configures and runs the service, and the Team Member uses it. The Owner is also a Team Member when asking questions.
- There is no separate Library Curator. With one shared API key and no per-user accounts, a separate curation role couldn't be enforced (Q1).
