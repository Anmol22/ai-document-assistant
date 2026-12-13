-- u1 baseline schema (contract C4). Forward-only: never edit this file after merge.

CREATE EXTENSION IF NOT EXISTS vector;

-- Owned by DocumentLibrary (entities.md: Document).
CREATE TABLE documents (
    id             uuid        PRIMARY KEY,
    file_name      text        NOT NULL,
    content_hash   char(64)    NOT NULL,
    size_bytes     bigint      NOT NULL,
    status         text        NOT NULL
        CHECK (status IN ('pending', 'processing', 'ready', 'failed')),
    failure_reason text        NULL
        CHECK (failure_reason IN ('NO_EXTRACTABLE_TEXT', 'UNREADABLE_PDF', 'EMBEDDING_UNAVAILABLE', 'INTERRUPTED')),
    page_count     int         NULL,
    uploaded_at    timestamptz NOT NULL,
    updated_at     timestamptz NOT NULL,
    CHECK ((status = 'failed') = (failure_reason IS NOT NULL))
);

-- Owned by KnowledgeIndex (entities.md: Chunk). Rows exist only for ready documents:
-- they are written in the same transaction as the switch to ready (BR3.1).
-- vector(768) is the pinned nomic-embed-text-v1.5 dimension (docs/adr/0001-pin-embedding-model.md).
CREATE TABLE chunks (
    id              uuid        PRIMARY KEY,
    document_id     uuid        NOT NULL REFERENCES documents (id) ON DELETE CASCADE,
    file_name       text        NOT NULL,
    page_number     int         NOT NULL CHECK (page_number >= 1),
    chunk_index     int         NOT NULL,
    text            text        NOT NULL,
    embedding       vector(768) NOT NULL,
    embedding_model text        NOT NULL,
    UNIQUE (document_id, page_number, chunk_index)
);

CREATE INDEX chunks_embedding_hnsw ON chunks USING hnsw (embedding vector_cosine_ops);
