package dev.docassistant.documents;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.docassistant.index.ChunkToStore;
import dev.docassistant.index.KnowledgeIndex;
import dev.docassistant.ingestion.IngestionQueue;
import dev.docassistant.support.ApiCalls;
import dev.docassistant.support.FakeModelGateway;
import dev.docassistant.support.PostgresIntegrationTest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/** Listing and deleting against the real database (AC3.1, AC3.2; BR15.1, BR15.2; NFR1.10, NFR6.11). */
@AutoConfigureMockMvc
class LibraryIT extends PostgresIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    KnowledgeIndex index;

    @Autowired
    IngestionQueue queue;

    @BeforeEach
    void clean() throws Exception {
        ApiCalls.awaitIdle(queue, Duration.ofSeconds(30));
        jdbc.sql("DELETE FROM documents").update();
    }

    @Test
    void anEmptyLibraryIsAnEmptyList() throws Exception {
        JsonNode list = ApiCalls.list(mvc);

        assertThat(list.isArray()).isTrue();
        assertThat(list).isEmpty();
    }

    @Test
    void theListIsNewestFirstWithTiesBrokenById() throws Exception {
        Instant older = Instant.parse("2026-11-10T09:00:00Z");
        Instant newer = Instant.parse("2026-11-12T09:00:00Z");
        UUID oldest = insert("ready", older, 3, 12);
        UUID tieLow = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID tieHigh = UUID.fromString("ffffffff-0000-0000-0000-000000000001");
        insert(tieHigh, "failed", newer, null, null);
        insert(tieLow, "pending", newer, null, null);

        JsonNode list = ApiCalls.list(mvc);

        List<String> ids = new ArrayList<>();
        list.forEach(entry -> ids.add(entry.get("id").asText()));
        assertThat(ids).containsExactly(tieLow.toString(), tieHigh.toString(), oldest.toString());
        JsonNode last = list.get(2);
        assertThat(last.get("status").asText()).isEqualTo("ready");
        assertThat(last.get("pageCount").asInt()).isEqualTo(3);
        assertThat(last.get("chunkCount").asInt()).isEqualTo(12);
        assertThat(last.get("fileName").asText()).isEqualTo("library.pdf");
        assertThat(list.get(1).get("failureReason").asText()).isEqualTo("UNREADABLE_PDF");
    }

    @Test
    void deletingAReadyDocumentRemovesAllOfItsChunks() throws Exception {
        UUID id = insert("ready", Instant.now(), 40, 2_000);
        List<ChunkToStore> chunks = new ArrayList<>();
        float[] vector = FakeModelGateway.vector("library chunk", 768);
        for (int i = 0; i < 2_000; i++) {
            chunks.add(new ChunkToStore("library.pdf", 1 + i / 50, i % 50, "chunk " + i, vector, "m"));
        }
        index.storeAll(id, chunks);
        assertThat(chunkCount(id)).isEqualTo(2_000);

        assertThat(ApiCalls.delete(mvc, id.toString())).isEqualTo(204);

        assertThat(chunkCount(id)).isZero();
        assertThat(ApiCalls.list(mvc)).isEmpty();
    }

    @Test
    void deletingAnUnknownDocumentIs404() throws Exception {
        assertThat(ApiCalls.delete(mvc, UUID.randomUUID().toString())).isEqualTo(404);
        assertThat(ApiCalls.delete(mvc, "not-a-uuid")).isEqualTo(400);
    }

    private UUID insert(String status, Instant uploadedAt, Integer pages, Integer chunkCount) {
        UUID id = UUID.randomUUID();
        insert(id, status, uploadedAt, pages, chunkCount);
        return id;
    }

    private void insert(UUID id, String status, Instant uploadedAt, Integer pages, Integer chunkCount) {
        Timestamp at = Timestamp.from(uploadedAt);
        jdbc.sql("""
                        INSERT INTO documents (id, file_name, content_hash, size_bytes, status, failure_reason,
                                               page_count, chunk_count, uploaded_at, updated_at)
                        VALUES (:id, 'library.pdf', :hash, 10, :status, :reason, :pages, :chunks, :at, :at)
                        """)
                .param("id", id)
                .param("hash", (id.toString().replace("-", "") + id.toString().replace("-", "")).substring(0, 64))
                .param("status", status)
                .param("reason", status.equals("failed") ? "UNREADABLE_PDF" : null)
                .param("pages", pages)
                .param("chunks", chunkCount)
                .param("at", at)
                .update();
    }

    private int chunkCount(UUID id) {
        return jdbc.sql("SELECT count(*) FROM chunks WHERE document_id = :id")
                .param("id", id)
                .query(Integer.class)
                .single();
    }
}
