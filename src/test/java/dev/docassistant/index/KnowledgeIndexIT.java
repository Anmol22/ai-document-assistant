package dev.docassistant.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.docassistant.support.FakeModelGateway;
import dev.docassistant.support.PostgresIntegrationTest;
import java.sql.Connection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;

class KnowledgeIndexIT extends PostgresIntegrationTest {

    private static final int DIMENSION = 768;

    @Autowired
    KnowledgeIndex index;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    DataSource dataSource;

    @BeforeEach
    void cleanDatabase() {
        jdbc.sql("DELETE FROM documents").update();
    }

    @Test
    void storesChunksAndSearchesClosestFirst() {
        UUID doc = document("ready");
        index.storeAll(
                doc,
                List.of(
                        chunk("alpha.pdf", 1, 0, "The Aurora project launch date is in March."),
                        chunk("alpha.pdf", 2, 0, "Budget tables and spending figures for the year."),
                        chunk("alpha.pdf", 3, 0, "Staff holiday rota and office plants.")));

        List<RetrievedChunk> results = index.search(FakeModelGateway.vector("Aurora launch date", 768), 2, Set.of(doc));

        assertThat(results).hasSize(2);
        assertThat(results.get(0).page()).isEqualTo(1);
        assertThat(results.get(0).documentId()).isEqualTo(doc);
        assertThat(results.get(0).fileName()).isEqualTo("alpha.pdf");
        assertThat(results.get(0).score()).isGreaterThan(results.get(1).score());
        assertThat(index.isEmpty()).isFalse();
    }

    @Test
    void scopedSearchOnlyReturnsChunksOfTheGivenDocuments() {
        UUID first = document("ready");
        UUID second = document("ready");
        index.storeAll(first, List.of(chunk("a.pdf", 1, 0, "Aurora launch date details.")));
        index.storeAll(second, List.of(chunk("b.pdf", 4, 0, "Aurora launch date repeated.")));

        List<RetrievedChunk> scoped = index.search(FakeModelGateway.vector("Aurora launch", 768), 5, Set.of(second));
        List<RetrievedChunk> both =
                index.search(FakeModelGateway.vector("Aurora launch", 768), 5, Set.of(first, second));

        assertThat(scoped).extracting(RetrievedChunk::documentId).containsOnly(second);
        assertThat(both).extracting(RetrievedChunk::documentId).containsExactlyInAnyOrder(first, second);
    }

    @Test
    void anEmptyIdSetReturnsNoRows() {
        UUID doc = document("ready");
        index.storeAll(doc, List.of(chunk("a.pdf", 1, 0, "Aurora launch date details.")));

        assertThat(index.search(FakeModelGateway.vector("Aurora", 768), 5, Set.of()))
                .isEmpty();
        assertThatThrownBy(() -> index.search(FakeModelGateway.vector("Aurora", 768), 0, Set.of(doc)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /**
     * ADR-011 at scale: about 20,000 chunks over 40 documents, with a 6-chunk target document. A one-document
     * filter still returns exactly topK rows, all from the target, closest first, and never through a
     * sequential scan. With fresh statistics PostgreSQL serves a 6-row document through the {@code
     * (document_id, ...)} key rather than HNSW (both are exact here); the whole-library filter, the common
     * case, goes through the HNSW index.
     */
    @Test
    void narrowFilterAtScaleReturnsTopKFromTheTargetThroughAnIndex() throws Exception {
        Random random = new Random(20_261_115L);
        UUID target = document("ready");
        storeRandom(target, 6, random);
        Set<UUID> all = new java.util.HashSet<>(Set.of(target));
        for (int d = 0; d < 39; d++) {
            UUID other = document("ready");
            all.add(other);
            storeRandom(other, 513, random);
        }
        jdbc.sql("ANALYZE chunks").update();
        assertThat(jdbc.sql("SELECT count(*) FROM chunks").query(Integer.class).single())
                .isBetween(19_500, 20_500);
        float[] query = unitVector(random);

        List<RetrievedChunk> results = index.search(query, 5, Set.of(target));

        assertThat(results).hasSize(5);
        assertThat(results).extracting(RetrievedChunk::documentId).containsOnly(target);
        for (int i = 1; i < results.size(); i++) {
            assertThat(results.get(i).score())
                    .isLessThanOrEqualTo(results.get(i - 1).score());
        }

        List<RetrievedChunk> wholeLibrary = index.search(query, 5, all);
        assertThat(wholeLibrary).hasSize(5);
        for (int i = 1; i < wholeLibrary.size(); i++) {
            assertThat(wholeLibrary.get(i).score())
                    .isLessThanOrEqualTo(wholeLibrary.get(i - 1).score());
        }

        try (Connection connection = dataSource.getConnection()) {
            JdbcKnowledgeIndex single = singleConnectionIndex(connection);
            String narrowPlan = String.join("\n", single.explain(query, 5, Set.of(target), ScanSettings.DEFAULTS));
            String widePlan = String.join("\n", single.explain(query, 5, all, ScanSettings.DEFAULTS));

            assertThat(narrowPlan).doesNotContain("Seq Scan on chunks").containsPattern("Index Scan .*on chunks_");
            assertThat(widePlan).contains("chunks_embedding_hnsw").doesNotContain("Seq Scan on chunks");
        }
    }

    @Test
    void scanSettingsDoNotLeakToTheNextStatementOnTheConnection() throws Exception {
        UUID doc = document("ready");
        index.storeAll(doc, List.of(chunk("a.pdf", 1, 0, "Aurora launch date details.")));

        try (Connection connection = dataSource.getConnection()) {
            JdbcKnowledgeIndex single = singleConnectionIndex(connection);
            JdbcClient sameConnection = JdbcClient.create(new SingleConnectionDataSource(connection, true));

            List<RetrievedChunk> results =
                    single.search(FakeModelGateway.vector("Aurora", 768), 5, Set.of(doc), new ScanSettings(12_345, 77));

            assertThat(results).hasSize(1);
            assertThat(setting(sameConnection, "hnsw.ef_search")).isNotEqualTo("77");
            assertThat(setting(sameConnection, "hnsw.max_scan_tuples")).isNotEqualTo("12345");
            assertThat(setting(sameConnection, "hnsw.iterative_scan")).isNotEqualTo("relaxed_order");
        }
    }

    @Test
    void removeAllAndDocumentDeletionCascade() {
        UUID kept = document("ready");
        UUID removed = document("ready");
        UUID cascaded = document("ready");
        index.storeAll(kept, List.of(chunk("k.pdf", 1, 0, "Kept chunk text.")));
        index.storeAll(removed, List.of(chunk("r.pdf", 1, 0, "Removed chunk text.")));
        index.storeAll(cascaded, List.of(chunk("c.pdf", 1, 0, "Cascaded chunk text.")));

        index.removeAll(removed);
        jdbc.sql("DELETE FROM documents WHERE id = :id").param("id", cascaded).update();

        assertThat(chunkCount(removed)).isZero();
        assertThat(chunkCount(cascaded)).isZero();
        assertThat(chunkCount(kept)).isEqualTo(1);
    }

    @Test
    void columnDimensionIs768AndStoredModelsAreReported() {
        assertThat(index.columnDimension()).isEqualTo(768);
        assertThat(index.isEmpty()).isTrue();
        assertThat(index.storedEmbeddingModels()).isEmpty();

        UUID doc = document("ready");
        index.storeAll(doc, List.of(chunk("m.pdf", 1, 0, "Model name check.")));

        assertThat(index.storedEmbeddingModels()).containsExactly(FakeModelGateway.MODEL_NAME);
    }

    @Test
    void rollbackOfTheCallersTransactionLeavesNoRows() {
        UUID doc = document("processing");

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                    index.storeAll(doc, List.of(chunk("t.pdf", 1, 0, "Rolled back text.")));
                    throw new IllegalStateException("simulated failure after storeAll");
                }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(chunkCount(doc)).isZero();
    }

    @Test
    void vectorOfTheWrongDimensionIsRejectedByTheColumn() {
        UUID doc = document("ready");
        ChunkToStore wrong = new ChunkToStore("w.pdf", 1, 0, "Wrong size.", new float[] {1f, 2f, 3f}, "m");

        assertThatThrownBy(() -> index.storeAll(doc, List.of(wrong))).isInstanceOf(RuntimeException.class);
        assertThat(chunkCount(doc)).isZero();
    }

    private static JdbcKnowledgeIndex singleConnectionIndex(Connection connection) {
        SingleConnectionDataSource single = new SingleConnectionDataSource(connection, true);
        return new JdbcKnowledgeIndex(
                JdbcClient.create(single),
                new NamedParameterJdbcTemplate(single),
                new DataSourceTransactionManager(single));
    }

    private static String setting(JdbcClient client, String name) {
        return client.sql("SELECT current_setting(:name, true)")
                .param("name", name)
                .query(String.class)
                .optional()
                .orElse(null);
    }

    private void storeRandom(UUID documentId, int count, Random random) {
        List<ChunkToStore> chunks = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            chunks.add(new ChunkToStore(
                    "synthetic.pdf",
                    1 + i / 4,
                    i % 4,
                    "synthetic chunk " + i,
                    unitVector(random),
                    FakeModelGateway.MODEL_NAME));
        }
        index.storeAll(documentId, chunks);
    }

    private static float[] unitVector(Random random) {
        float[] vector = new float[DIMENSION];
        double norm = 0;
        for (int i = 0; i < DIMENSION; i++) {
            vector[i] = (float) random.nextGaussian();
            norm += vector[i] * vector[i];
        }
        float scale = (float) (1.0 / Math.sqrt(norm));
        for (int i = 0; i < DIMENSION; i++) {
            vector[i] *= scale;
        }
        return vector;
    }

    private UUID document(String status) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.sql("""
                        INSERT INTO documents (id, file_name, content_hash, size_bytes, status, uploaded_at, updated_at)
                        VALUES (:id, 'test.pdf', :hash, 10, :status, :now, :now)
                        """)
                .param("id", id)
                // One hash per row: migration V2 allows one active document per content hash (u3 BR12.3).
                .param("hash", (id.toString().replace("-", "") + id.toString().replace("-", "")).substring(0, 64))
                .param("status", status)
                .param("now", java.sql.Timestamp.from(now))
                .update();
        return id;
    }

    private int chunkCount(UUID documentId) {
        return jdbc.sql("SELECT count(*) FROM chunks WHERE document_id = :id")
                .param("id", documentId)
                .query(Integer.class)
                .single();
    }

    private static ChunkToStore chunk(String fileName, int page, int index, String text) {
        return new ChunkToStore(
                fileName, page, index, text, FakeModelGateway.vector(text, 768), FakeModelGateway.MODEL_NAME);
    }
}
