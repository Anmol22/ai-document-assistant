# Intent Statement: AI Document Assistant

## Problem Statement

An internal team wastes time hunting for answers inside long PDF documents. [Q2]

Those documents are confidential, so they cannot be sent to a third-party LLM API; any assistant must keep documents and processing on the team's own infrastructure. [Q2]

The team needs a service where they upload PDF documents and ask natural-language questions, and get back answers with citations to the source document and page for each supporting passage. [desc]

## Target Customer

One internal team sharing a single deployment. [Q1]

The documents form one shared library for that team, the service runs in Docker on a shared host, and access is protected by a simple API key. [Q1]

The team benefits by finding answers in their documents quickly while their confidential documents stay on their own infrastructure. [Q2]

## Success Metrics

| Priority | Metric | Pass criterion | Source |
|----------|--------|----------------|--------|
| 1 | Citation correctness | Every answer cites the correct source document and page for its supporting text | [Q3] |
| 1 | Honest "not found" | When the uploaded documents do not contain the answer, the response says so instead of answering | [Q3] |
| 2 | Answer latency | An answer returns within a few seconds | [Q3] |
| 2 | Confidentiality | No document content is sent to a third-party LLM API | [Q2] |

## Initiative Trigger

The primary trigger is building a reference implementation of production-quality retrieval-augmented question answering with citations. [Q4]

It is driven by the privacy need to keep confidential documents on local infrastructure. [Q4]

## Initial Scope Signal

- Workflow-selected scope: `mvp` (workflow-selected). [scope]
- In this first version: PDF upload via a REST API, question answering via a REST endpoint, answers with document-and-page citations, unit tests, a README with architecture decisions, and a Docker setup, kept simple and production-quality. [desc]
- In this first version: access protected by a simple shared API key. [Q1] [Q7]
- Out of this first version: a web user interface, OCR, and non-PDF formats; the first version handles text-based PDFs only. [Q7]
- Out of this first version: conversation memory across questions and streaming responses. [Q7]

## Assumptions & Open Questions

None.
