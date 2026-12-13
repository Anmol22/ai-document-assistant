package dev.docassistant.documents;

import static org.assertj.core.api.Assertions.assertThat;

import dev.docassistant.support.PostgresIntegrationTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The readiness lookups against the real {@code documents} table (u2 BR7.1-BR7.3, scalability-design 2). */
class DocumentReadinessIT extends PostgresIntegrationTest {

    @Autowired
    DocumentLibrary library;

    @Autowired
    JdbcClient jdbc;

    private UUID pending;
    private UUID processing;
    private UUID readyA;
    private UUID readyB;
    private UUID failed;

    @BeforeEach
    void seed() {
        jdbc.sql("DELETE FROM documents").update();
        pending = insert("pending");
        processing = insert("processing");
        readyA = insert("ready");
        readyB = insert("ready");
        failed = insert("failed");
    }

    @Test
    void readyIdsKeepsOnlyReadyDocumentsFromTheGivenSet() {
        assertThat(library.readyIds(Set.of(pending, processing, readyA, failed)))
                .containsExactly(readyA);
        assertThat(library.readyIds(Set.of(readyA, readyB))).containsExactlyInAnyOrder(readyA, readyB);
    }

    @Test
    void allReadyIdsCoversTheWholeLibrary() {
        assertThat(library.allReadyIds()).containsExactlyInAnyOrder(readyA, readyB);
    }

    @Test
    void existingIdsFindsEveryStateAndDropsUnknownIds() {
        UUID unknown = UUID.randomUUID();

        assertThat(library.existingIds(Set.of(pending, processing, readyA, failed, unknown)))
                .containsExactlyInAnyOrder(pending, processing, readyA, failed);
        assertThat(library.readyIds(Set.of(unknown))).isEmpty();
    }

    @Test
    void anEmptyInputSetGivesNothingWithoutAQuery() {
        assertThat(library.existingIds(Set.of())).isEmpty();
        assertThat(library.readyIds(Set.of())).isEmpty();
    }

    @Test
    void anEmptyLibraryHasNoReadyDocuments() {
        jdbc.sql("DELETE FROM documents").update();

        assertThat(library.allReadyIds()).isEmpty();
    }

    private UUID insert(String status) {
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.sql("""
                        INSERT INTO documents (id, file_name, content_hash, size_bytes, status, failure_reason,
                                               page_count, uploaded_at, updated_at)
                        VALUES (:id, 'f.pdf', :hash, 10, :status, :reason, :pages, :now, :now)
                        """)
                .param("id", id)
                .param("hash", (id.toString().replace("-", "") + id.toString().replace("-", "")).substring(0, 64))
                .param("status", status)
                .param("reason", status.equals("failed") ? "UNREADABLE_PDF" : null)
                .param("pages", status.equals("ready") ? 1 : null)
                .param("now", now)
                .update();
        return id;
    }
}
