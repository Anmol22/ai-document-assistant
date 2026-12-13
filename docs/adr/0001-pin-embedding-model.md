# ADR 0001: Pin the embedding model and its dimension

**Status:** Accepted (2026-11-15, delivery-planning Q3)

## Context

Every stored chunk carries a vector produced by one embedding model. Vectors from different models
live in different spaces: comparing a question embedded by model B with chunks embedded by model A
returns plausible-looking but wrong neighbours, so citations silently point at the wrong pages. The
pgvector column also has a fixed dimension, so a model with a different vector length cannot be
stored at all.

## Decision

- The embedding model is pinned to **nomic-embed-text-v1.5** with **768** dimensions
  (`EMBEDDING_MODEL`, `EMBEDDING_DIMENSION` in `.env`; the column is `chunks.embedding vector(768)`
  in `V1__baseline.sql`).
- Every chunk stores the name of the model that embedded it (`chunks.embedding_model`, BR3.2).
- At startup, `StartupChecks` refuses to start (BR5.4, BR5.5) when:
  - the configured dimension differs from the column dimension, or
  - a probe embedding from the configured model has a different length than the column, or
  - any stored chunk names a different embedding model than the configured one.
  The error names both values and points to this note.

## Re-embedding note

Changing the embedding model (or its dimension) requires re-embedding every document:

1. Back up the database (`pg_dump`).
2. If the dimension changes, add a new forward-only migration that alters `chunks.embedding` to the
   new `vector(n)` and rebuilds the HNSW index.
3. Delete the stored chunks and re-ingest every document with the new model (re-upload in v1).
4. Update `EMBEDDING_MODEL` and `EMBEDDING_DIMENSION`, restart, and run the smoke check.

## Consequences

- *Positive:* a model swap can never silently corrupt retrieval; the service stops with a clear
  message instead.
- *Negative:* swapping the model is a deliberate maintenance task, not a configuration change.
- *Security:* none. The model still runs only in the local LM Studio.

## Alternatives rejected

- *No pin, trust configuration:* a changed model would mix vector spaces without any error.
- *Store vectors of several models side by side:* more columns and more complex queries for a
  single-user v1 that needs only one model.
