-- u3 (contract C4 addition). Forward-only: never edit this file after merge.

-- BR12.3, NFR7.9: at most one ACTIVE document per content hash. Failed documents free their hash, and a
-- deleted document no longer exists. On a database that already holds two active rows with the same hash
-- this fails and startup stops; no data is dropped (reliability-design §6).
CREATE UNIQUE INDEX documents_active_hash_uq ON documents (content_hash)
    WHERE status IN ('pending', 'processing', 'ready');

-- NFR1.10: the library list, newest first with ties broken by id, without a sort over the table.
CREATE INDEX documents_uploaded_at_idx ON documents (uploaded_at DESC, id);

-- Written by the ready transaction, so the list never counts chunks (performance-design §2).
ALTER TABLE documents ADD COLUMN chunk_count int NULL;
