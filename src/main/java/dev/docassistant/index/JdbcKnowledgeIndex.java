package dev.docassistant.index;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * pgvector-backed {@link KnowledgeIndex} with explicit SQL (tech-stack decision: plain JDBC). Spring's
 * JDBC templates bind to the current transaction, so the writes join the caller's transaction.
 */
@Repository
class JdbcKnowledgeIndex implements KnowledgeIndex {

    private static final String INSERT = """
            INSERT INTO chunks (id, document_id, file_name, page_number, chunk_index, text, embedding, embedding_model)
            VALUES (:id, :documentId, :fileName, :page, :chunkIndex, :text, CAST(:embedding AS vector), :embeddingModel)
            """;

    /** The filtered top-K query of ADR-011: index candidates first, then an exact re-sort. */
    static final String SEARCH = """
            SELECT id, document_id, file_name, page_number, text, distance
            FROM (
                SELECT id, document_id, file_name, page_number, text,
                       embedding <=> CAST(:query AS vector) AS distance
                FROM chunks
                WHERE document_id = ANY(CAST(:ids AS uuid[]))
                ORDER BY embedding <=> CAST(:query AS vector)
                LIMIT :topK
            ) candidates
            ORDER BY distance, id
            """;

    private final JdbcClient jdbc;
    private final NamedParameterJdbcTemplate batch;
    private final TransactionTemplate readOnly;

    JdbcKnowledgeIndex(
            JdbcClient jdbc, NamedParameterJdbcTemplate batch, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.batch = batch;
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
    }

    @Override
    public void storeAll(UUID documentId, List<ChunkToStore> chunks) {
        if (chunks.isEmpty()) {
            return;
        }
        SqlParameterSource[] rows = new SqlParameterSource[chunks.size()];
        for (int i = 0; i < chunks.size(); i++) {
            ChunkToStore chunk = chunks.get(i);
            rows[i] = new MapSqlParameterSource()
                    .addValue("id", UUID.randomUUID())
                    .addValue("documentId", documentId)
                    .addValue("fileName", chunk.fileName())
                    .addValue("page", chunk.page())
                    .addValue("chunkIndex", chunk.chunkIndex())
                    .addValue("text", chunk.text())
                    .addValue("embedding", vectorLiteral(chunk.embedding()))
                    .addValue("embeddingModel", chunk.embeddingModel());
        }
        batch.batchUpdate(INSERT, rows);
    }

    @Override
    public void removeAll(UUID documentId) {
        jdbc.sql("DELETE FROM chunks WHERE document_id = :documentId")
                .param("documentId", documentId)
                .update();
    }

    /**
     * Runs in its own read-only transaction: the three {@code SET LOCAL} statements apply to this query only
     * and end with the transaction, so they never leak to the pooled connection (ADR-011). The inner query
     * lets the HNSW index pick about {@code topK} candidates (iterative scans keep going past rows the filter
     * drops); {@code relaxed_order} may return them slightly out of order, so the outer query re-sorts by
     * exact distance. The score is {@code 1 - distance}; it can be negative and is passed on as is.
     */
    @Override
    public List<RetrievedChunk> search(float[] query, int topK, Set<UUID> readyIds, ScanSettings settings) {
        if (topK < 1) {
            throw new IllegalArgumentException("topK must be >= 1");
        }
        if (readyIds.isEmpty()) {
            return List.of();
        }
        String vector = vectorLiteral(query);
        String ids = uuidArrayLiteral(readyIds);
        List<RetrievedChunk> results = readOnly.execute(status -> {
            applyScanSettings(settings);
            return jdbc.sql(SEARCH)
                    .param("query", vector)
                    .param("ids", ids)
                    .param("topK", topK)
                    .query((rs, rowNum) -> new RetrievedChunk(
                            rs.getObject("id", UUID.class),
                            rs.getObject("document_id", UUID.class),
                            rs.getString("file_name"),
                            rs.getInt("page_number"),
                            rs.getString("text"),
                            1.0 - rs.getDouble("distance")))
                    .list();
        });
        return results == null ? List.of() : results;
    }

    /**
     * The plan of {@link #SEARCH} with the same settings in the same transaction, one line per row (ADR-011
     * plan check: the filtered search must keep using the HNSW index).
     */
    List<String> explain(float[] query, int topK, Set<UUID> readyIds, ScanSettings settings) {
        String vector = vectorLiteral(query);
        String ids = uuidArrayLiteral(readyIds);
        List<String> plan = readOnly.execute(status -> {
            applyScanSettings(settings);
            return jdbc.sql("EXPLAIN " + SEARCH)
                    .param("query", vector)
                    .param("ids", ids)
                    .param("topK", topK)
                    .query(String.class)
                    .list();
        });
        return plan == null ? List.of() : plan;
    }

    /** The per-query settings; joins the current transaction, so they end with it. */
    void applyScanSettings(ScanSettings settings) {
        jdbc.sql("SET LOCAL hnsw.iterative_scan = relaxed_order").update();
        // SET does not take bind parameters; both values are validated integers (ScanSettings).
        jdbc.sql("SET LOCAL hnsw.max_scan_tuples = " + settings.maxScanTuples()).update();
        jdbc.sql("SET LOCAL hnsw.ef_search = " + settings.efSearch()).update();
    }

    /** A PostgreSQL {@code uuid[]} literal; UUIDs contain only hex digits and dashes. */
    static String uuidArrayLiteral(Set<UUID> ids) {
        StringJoiner joiner = new StringJoiner(",", "{", "}");
        for (UUID id : ids) {
            joiner.add(id.toString());
        }
        return joiner.toString();
    }

    @Override
    public boolean isEmpty() {
        return !jdbc.sql("SELECT EXISTS (SELECT 1 FROM chunks)")
                .query(Boolean.class)
                .single();
    }

    @Override
    public int columnDimension() {
        // For a pgvector column, atttypmod holds the declared dimension.
        return jdbc.sql("""
                        SELECT atttypmod FROM pg_attribute
                        WHERE attrelid = 'chunks'::regclass AND attname = 'embedding'
                        """).query(Integer.class).single();
    }

    @Override
    public Set<String> storedEmbeddingModels() {
        return new LinkedHashSet<>(jdbc.sql("SELECT DISTINCT embedding_model FROM chunks ORDER BY embedding_model")
                .query(String.class)
                .list());
    }

    static String vectorLiteral(float[] vector) {
        StringBuilder sb = new StringBuilder(vector.length * 10).append('[');
        for (int i = 0; i < vector.length; i++) {
            if (!Float.isFinite(vector[i])) {
                throw new IllegalArgumentException("embedding values must be finite");
            }
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vector[i]);
        }
        return sb.append(']').toString();
    }
}
