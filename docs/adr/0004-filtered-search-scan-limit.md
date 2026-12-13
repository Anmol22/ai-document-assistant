# ADR 0004: Filtered search keeps the HNSW index with a raised scan limit

**Status:** Accepted (owner, u2 NFR design Q2). Carries ADR-011 from the u2 design.

## Context

- A question may be limited to chosen documents (`documentIds`). FR4.3 and AC1.4.2 require such a narrow
  filter to still return up to `topK` chunks when the documents have them.
- With a plain HNSW scan, PostgreSQL applies the filter after the index has produced its candidates, so a
  filter that matches a small share of the library can return fewer than `topK` rows.
- pgvector 0.8 adds iterative index scans, which keep scanning past rows the filter drops. They stop at
  `hnsw.max_scan_tuples`, whose default (20,000) is below the NFR6 bound of about 60,000 to 120,000 chunks.

## Decision

- Keep HNSW for every search. The scope is always explicit: whole-library questions pass every ready
  document's ID, so both kinds of question take the same path.
- Run each search in its own read-only transaction that sets, with `SET LOCAL` (so nothing leaks to a
  pooled connection):
  - `hnsw.iterative_scan = relaxed_order`;
  - `hnsw.max_scan_tuples = 200000` (`ANSWERING_SEARCH_MAX_SCAN_TUPLES`);
  - `hnsw.ef_search = 100` (`ANSWERING_SEARCH_EF_SEARCH`).
- The inner query selects `topK` candidates by distance through the index; the outer query re-sorts them by
  exact distance, because `relaxed_order` may return them slightly out of order.

## Consequences

- *Positive:* scoped questions keep an index path, protecting the 15 s p95. An integration test seeds about
  20,000 chunks and checks that a one-document filter returns exactly `topK` rows from that document, closest
  first, with no sequential scan, and that the whole-library search uses the HNSW index.
- *Observed:* with fresh statistics, PostgreSQL serves a very small document through the
  `(document_id, page_number, chunk_index)` key and an exact sort instead of HNSW. That plan is also exact and
  cheap, so the test accepts either index path for the narrow filter.
- *Negative:* a filtered search over a tiny share of a very large library may visit up to 200,000 index
  tuples (milliseconds to tens of milliseconds).
- *Capacity:* past about 200,000 chunks the scan limit must rise, or the fallback below applies. Raising it
  is a configuration change.
- *Security:* no change. The setting values are validated integers; the document IDs are bound as one
  `uuid[]` parameter.

## Fallback

Exact (non-index) search for filtered questions. It is always complete but about 0.3 to 1 s slower at the
capacity bound on the questions users scope most often. Switching is a change to one query, and it is kept
as the fallback if filtered results prove unreliable under tuning.

## Alternatives rejected

- *`strict_order` iterative scans:* they return fewer rows than `relaxed_order` for narrow filters.
- *Exact search for every filtered question now:* slower on the common scoped question, with no correctness
  gain over iterative scans at the v1 capacity.
