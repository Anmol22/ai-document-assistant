package dev.docassistant.documents;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** JDBC access to the {@code documents} table. Status changes only follow the allowed transitions (BR1.3). */
@Repository
class DocumentRepository {

    /** The partial unique index of migration V2 (BR12.3). */
    static final String ACTIVE_HASH_INDEX = "documents_active_hash_uq";

    private final JdbcClient jdbc;

    DocumentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Inserts a new document.
     *
     * @throws org.springframework.dao.DuplicateKeyException when an active document already holds the hash
     *     (the {@value #ACTIVE_HASH_INDEX} index, SQLState 23505)
     */
    void insert(Document document) {
        jdbc.sql("""
                        INSERT INTO documents (id, file_name, content_hash, size_bytes, status, failure_reason,
                                               page_count, uploaded_at, updated_at)
                        VALUES (:id, :fileName, :contentHash, :sizeBytes, :status, NULL, NULL, :uploadedAt, :updatedAt)
                        """)
                .param("id", document.id())
                .param("fileName", document.fileName())
                .param("contentHash", document.contentHash())
                .param("sizeBytes", document.sizeBytes())
                .param("status", document.status().value())
                .param("uploadedAt", Timestamp.from(document.uploadedAt()))
                .param("updatedAt", Timestamp.from(document.updatedAt()))
                .update();
    }

    Optional<Document> findById(UUID id) {
        return jdbc.sql("SELECT * FROM documents WHERE id = :id")
                .param("id", id)
                .query(DocumentRepository::map)
                .optional();
    }

    /** The status only: a primary-key read used before every page and batch (BR15.4). */
    Optional<Document.Status> findStatus(UUID id) {
        return jdbc.sql("SELECT status FROM documents WHERE id = :id")
                .param("id", id)
                .query(String.class)
                .optional()
                .map(Document.Status::fromValue);
    }

    Optional<String> findFileName(UUID id) {
        return jdbc.sql("SELECT file_name FROM documents WHERE id = :id")
                .param("id", id)
                .query(String.class)
                .optional();
    }

    /** The active (pending, processing or ready) document with this content hash, if any (BR12.1). */
    Optional<UUID> findActiveByHash(String contentHash) {
        return jdbc.sql("""
                        SELECT id FROM documents
                        WHERE content_hash = :hash AND status IN ('pending', 'processing', 'ready')
                        """).param("hash", contentHash).query(UUID.class).optional();
    }

    /** Every document, newest first, ties broken by ID (BR15.1); served by {@code documents_uploaded_at_idx}. */
    List<Document> findAllNewestFirst() {
        return jdbc.sql("SELECT * FROM documents ORDER BY uploaded_at DESC, id")
                .query(DocumentRepository::map)
                .list();
    }

    /** The given IDs that name a document, in any state (primary-key lookup, u2 BR7.1). */
    Set<UUID> existingIds(Set<UUID> ids) {
        if (ids.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.sql("SELECT id FROM documents WHERE id IN (:ids)")
                .param("ids", List.copyOf(ids))
                .query(UUID.class)
                .list());
    }

    /** The given IDs whose document is {@code ready} (primary-key lookup, u2 BR7.2). */
    Set<UUID> readyIds(Set<UUID> ids) {
        if (ids.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.sql("SELECT id FROM documents WHERE id IN (:ids) AND status = 'ready'")
                .param("ids", List.copyOf(ids))
                .query(UUID.class)
                .list());
    }

    /** Every {@code ready} document's ID (u2 BR7.2, BR7.3). */
    Set<UUID> allReadyIds() {
        return new HashSet<>(jdbc.sql("SELECT id FROM documents WHERE status = 'ready'")
                .query(UUID.class)
                .list());
    }

    /** Moves {@code from} to {@code to}; false when the document is not in {@code from}. */
    boolean transition(UUID id, Document.Status from, Document.Status to, Instant now) {
        return jdbc.sql("UPDATE documents SET status = :to, updated_at = :now WHERE id = :id AND status = :from")
                        .param("to", to.value())
                        .param("now", Timestamp.from(now))
                        .param("id", id)
                        .param("from", from.value())
                        .update()
                == 1;
    }

    /** Locks the row for the rest of the transaction and returns its status ({@code SELECT ... FOR UPDATE}). */
    Optional<Document.Status> lockStatus(UUID id) {
        return jdbc.sql("SELECT status FROM documents WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query(String.class)
                .optional()
                .map(Document.Status::fromValue);
    }

    void markReady(UUID id, int pageCount, int chunkCount, Instant now) {
        jdbc.sql("""
                        UPDATE documents SET status = 'ready', page_count = :pageCount, chunk_count = :chunkCount,
                                             updated_at = :now
                        WHERE id = :id AND status = 'processing'
                        """)
                .param("pageCount", pageCount)
                .param("chunkCount", chunkCount)
                .param("now", Timestamp.from(now))
                .param("id", id)
                .update();
    }

    /** Fails a pending or processing document; false when it is in neither state. */
    boolean markFailed(UUID id, Document.FailureReason reason, Instant now) {
        return jdbc.sql("""
                                UPDATE documents SET status = 'failed', failure_reason = :reason, updated_at = :now
                                WHERE id = :id AND status IN ('pending', 'processing')
                                """)
                        .param("reason", reason.name())
                        .param("now", Timestamp.from(now))
                        .param("id", id)
                        .update()
                == 1;
    }

    /** Fails every pending or processing document as {@code INTERRUPTED} and returns their IDs (BR14.1). */
    List<UUID> failAllUnfinished(Instant now) {
        return jdbc.sql("""
                        UPDATE documents SET status = 'failed', failure_reason = 'INTERRUPTED', updated_at = :now
                        WHERE status IN ('pending', 'processing')
                        RETURNING id
                        """).param("now", Timestamp.from(now)).query(UUID.class).list();
    }

    /** The number of chunks a document has (read inside the delete transaction for its log line). */
    int countChunks(UUID id) {
        return jdbc.sql("SELECT count(*) FROM chunks WHERE document_id = :id")
                .param("id", id)
                .query(Integer.class)
                .single();
    }

    /** Deletes the row; its chunks go with it ({@code ON DELETE CASCADE}). Returns the rows deleted. */
    int delete(UUID id) {
        return jdbc.sql("DELETE FROM documents WHERE id = :id").param("id", id).update();
    }

    private static Document map(ResultSet rs, int rowNum) throws SQLException {
        String reason = rs.getString("failure_reason");
        return new Document(
                rs.getObject("id", UUID.class),
                rs.getString("file_name"),
                rs.getString("content_hash"),
                rs.getLong("size_bytes"),
                Document.Status.fromValue(rs.getString("status")),
                reason == null ? null : Document.FailureReason.valueOf(reason),
                nullableInt(rs, "page_count"),
                nullableInt(rs, "chunk_count"),
                rs.getTimestamp("uploaded_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private static Integer nullableInt(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }
}
