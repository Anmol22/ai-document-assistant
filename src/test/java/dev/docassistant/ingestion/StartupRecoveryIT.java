package dev.docassistant.ingestion;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.docassistant.documents.UploadStore;
import dev.docassistant.fixtures.TestPdfs;
import dev.docassistant.index.ChunkToStore;
import dev.docassistant.index.KnowledgeIndex;
import dev.docassistant.support.ApiCalls;
import dev.docassistant.support.FakeModelGateway;
import dev.docassistant.support.PostgresIntegrationTest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Startup recovery against the real database and upload directory (WF-S; BR14.1, BR14.2; AC2.9). */
@AutoConfigureMockMvc
class StartupRecoveryIT extends PostgresIntegrationTest {

    @Autowired
    StartupRecovery recovery;

    @Autowired
    UploadStore uploads;

    @Autowired
    KnowledgeIndex index;

    @Autowired
    IngestionQueue queue;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MockMvc mvc;

    @Autowired
    FakeModelGateway gateway;

    @BeforeEach
    void clean() throws Exception {
        ApiCalls.awaitIdle(queue, Duration.ofSeconds(30));
        jdbc.sql("DELETE FROM documents").update();
        gateway.reset();
    }

    @Test
    void unfinishedDocumentsFailInterruptedLoseTheirChunksAndLeftoverFilesAreSwept() throws Exception {
        byte[] pendingBytes = TestPdfs.pdf(List.of("Pending public sample about the reading room."));
        UUID pending = insert("pending", sha256(pendingBytes), null);
        UUID processing = insert("processing", hash('1'), null);
        UUID ready = insert("ready", hash('2'), null);
        UUID failed = insert("failed", hash('3'), "UNREADABLE_PDF");
        index.storeAll(processing, List.of(chunk("half-done chunk")));
        index.storeAll(ready, List.of(chunk("ready chunk one"), chunk("ready chunk two")));
        uploads.ensureDirectories();
        Files.write(uploads.pathFor(pending), pendingBytes);
        Files.write(uploads.pathFor(processing), pendingBytes);
        Files.write(uploads.directory().resolve("multipart").resolve("upload_leftover.tmp"), pendingBytes);

        recovery.recover();

        assertThat(statusOf(pending)).isEqualTo("failed:INTERRUPTED");
        assertThat(statusOf(processing)).isEqualTo("failed:INTERRUPTED");
        assertThat(statusOf(ready)).isEqualTo("ready:-");
        assertThat(statusOf(failed)).isEqualTo("failed:UNREADABLE_PDF");
        assertThat(chunks(processing)).isZero();
        assertThat(chunks(ready)).isEqualTo(2);
        assertThat(regularFiles(uploads.directory())).isZero();
        assertThat(uploads.directory().resolve("multipart")).isDirectory();

        MvcResult again = ApiCalls.uploadRaw(mvc, "again.pdf", "application/pdf", pendingBytes);
        assertThat(again.getResponse().getStatus()).isEqualTo(202);
        JsonNode accepted = ApiCalls.json(again);
        assertThat(ApiCalls.awaitFinalStatus(mvc, accepted.get("id").asText(), Duration.ofSeconds(30))
                        .get("status")
                        .asText())
                .isEqualTo("ready");
    }

    @Test
    void recoveryWithNothingToDoChangesNothing() throws Exception {
        UUID ready = insert("ready", hash('4'), null);

        recovery.recover();
        recovery.recover();

        assertThat(statusOf(ready)).isEqualTo("ready:-");
        assertThat(regularFiles(uploads.directory())).isZero();
    }

    @Test
    void recoveryRunsBeforeTheQueueAndTheServer() {
        assertThat(recovery.getPhase()).isLessThan(queue.getPhase());
        assertThat(recovery.isRunning()).isTrue();
        assertThat(queue.isRunning()).isTrue();
    }

    private UUID insert(String status, String hash, String reason) {
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.sql("""
                        INSERT INTO documents (id, file_name, content_hash, size_bytes, status, failure_reason,
                                               page_count, uploaded_at, updated_at)
                        VALUES (:id, 'seed.pdf', :hash, 10, :status, :reason, :pages, :now, :now)
                        """)
                .param("id", id)
                .param("hash", hash)
                .param("status", status)
                .param("reason", reason)
                .param("pages", status.equals("ready") ? 1 : null)
                .param("now", now)
                .update();
        return id;
    }

    private String statusOf(UUID id) {
        return jdbc.sql("SELECT status || ':' || coalesce(failure_reason, '-') FROM documents WHERE id = :id")
                .param("id", id)
                .query(String.class)
                .single();
    }

    private int chunks(UUID id) {
        return jdbc.sql("SELECT count(*) FROM chunks WHERE document_id = :id")
                .param("id", id)
                .query(Integer.class)
                .single();
    }

    private static long regularFiles(Path dir) throws Exception {
        try (Stream<Path> files = Files.walk(dir)) {
            return files.filter(Files::isRegularFile).count();
        }
    }

    private static ChunkToStore chunk(String text) {
        return new ChunkToStore(
                "seed.pdf",
                1,
                Math.abs(text.hashCode() % 1000),
                text,
                FakeModelGateway.vector(text, 768),
                FakeModelGateway.MODEL_NAME);
    }

    private static String hash(char c) {
        return String.valueOf(c).repeat(64);
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
