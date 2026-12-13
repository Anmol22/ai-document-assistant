# Scalability Requirements: u3-ingestion-lifecycle

Sources: `inception/requirements-analysis/requirements.md` (NFR6, FR2.11), `construction/u3-ingestion-lifecycle/functional-design/functional-spec.md` (WF-I) and `rules.md` (BR13.3), and `inception/contract-design/contract-summary.md` (C4).

## Load projection

- **Library size:** about 50 PDFs of up to about 800 pages (NFR6), uploaded over time. Bulk loading of a few documents in a row is the realistic peak.
- **Bottleneck:** one GPU shared by embeddings and chat. Ingestion concurrency is therefore 1 by default (FR2.11).

## Requirements

| ID | Requirement | Verified by |
|---|---|---|
| NFR6.9 | Ingestion runs on a fixed pool of `concurrency` workers (default 1, configurable) with an unbounded first-in-first-out queue of document IDs. Extra uploads stay `pending` in arrival order (BR13.3, AC2.8.3) | Integration test: two uploads with concurrency 1, the second stays `pending` until the first ends |
| NFR6.10 | Disk use for pending uploads is bounded by the documents actually queued (at most `maxUploadSize` each). Files are deleted on every ending (BR13.2) | Tests from NFR2.5 |
| NFR6.11 | Deleting a document removes its chunks with one statement keyed by document ID, which stays fast at about 2,000 chunks for an 800-page PDF | Integration test with about 2,000 chunks |

## Not in scope

- No horizontal scaling and no shared queue. The queue is in-process. A restart fails pending documents (FR2.10), which is accepted.
