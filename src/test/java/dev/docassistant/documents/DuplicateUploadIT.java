package dev.docassistant.documents;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.docassistant.fixtures.TestPdfs;
import dev.docassistant.gateway.ModelUnavailableException;
import dev.docassistant.ingestion.IngestionQueue;
import dev.docassistant.support.ApiCalls;
import dev.docassistant.support.FakeModelGateway;
import dev.docassistant.support.PostgresIntegrationTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Duplicate detection, sequential and concurrent (AC2.5, AC2.9.2; BR12.1-BR12.3; NFR7.9). */
@AutoConfigureMockMvc
class DuplicateUploadIT extends PostgresIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    FakeModelGateway gateway;

    @Autowired
    IngestionQueue queue;

    private final ExecutorService uploaders = Executors.newFixedThreadPool(2);

    @BeforeEach
    void clean() throws Exception {
        ApiCalls.awaitIdle(queue, Duration.ofSeconds(30));
        jdbc.sql("DELETE FROM documents").update();
        gateway.reset();
    }

    @AfterEach
    void tearDown() {
        uploaders.shutdownNow();
        gateway.reset();
    }

    @Test
    void theSameFileTwiceIsAcceptedThenRejectedWithTheExistingId() throws Exception {
        byte[] pdf = TestPdfs.pdf(List.of("Duplicate sample page one."));

        JsonNode first = ApiCalls.upload(mvc, "first.pdf", pdf);
        MvcResult second = ApiCalls.uploadRaw(mvc, "second-name.pdf", "application/pdf", pdf);

        assertThat(second.getResponse().getStatus()).isEqualTo(409);
        JsonNode body = ApiCalls.json(second);
        assertThat(body.get("code").asText()).isEqualTo("DUPLICATE_DOCUMENT");
        assertThat(body.get("existingDocumentId").asText())
                .isEqualTo(first.get("id").asText());
        assertThat(second.getResponse().getContentAsString()).doesNotContain("first.pdf");
        assertThat(count()).isEqualTo(1);
    }

    @Test
    void twoParallelIdenticalUploadsGiveExactlyOneAcceptanceAndOneConflict() throws Exception {
        byte[] pdf = TestPdfs.pdf(List.of("Parallel duplicate sample page."));
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            String name = "parallel-" + i + ".pdf";
            results.add(uploaders.submit(() -> {
                start.await();
                return ApiCalls.uploadRaw(mvc, name, "application/pdf", pdf)
                        .getResponse()
                        .getStatus();
            }));
        }

        start.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> result : results) {
            statuses.add(result.get(30, TimeUnit.SECONDS));
        }

        assertThat(statuses).containsExactlyInAnyOrder(202, 409);
        assertThat(count()).isEqualTo(1);
    }

    @Test
    void afterTheFirstFailsTheSameFileIsAcceptedAgain() throws Exception {
        byte[] pdf = TestPdfs.pdf(List.of("Failing then retried sample page."));
        gateway.failEveryCallWith(() -> new ModelUnavailableException("down", null));
        JsonNode first = ApiCalls.upload(mvc, "a.pdf", pdf);
        assertThat(ApiCalls.awaitFinalStatus(mvc, first.get("id").asText(), Duration.ofSeconds(30))
                        .get("failureReason")
                        .asText())
                .isEqualTo("EMBEDDING_UNAVAILABLE");
        gateway.reset();

        MvcResult again = ApiCalls.uploadRaw(mvc, "a.pdf", "application/pdf", pdf);

        assertThat(again.getResponse().getStatus()).isEqualTo(202);
        assertThat(ApiCalls.awaitFinalStatus(mvc, ApiCalls.json(again).get("id").asText(), Duration.ofSeconds(30))
                        .get("status")
                        .asText())
                .isEqualTo("ready");
    }

    @Test
    void afterTheFirstIsDeletedTheSameFileIsAcceptedAgain() throws Exception {
        byte[] pdf = TestPdfs.pdf(List.of("Deleted then retried sample page."));
        JsonNode first = ApiCalls.upload(mvc, "a.pdf", pdf);
        ApiCalls.awaitFinalStatus(mvc, first.get("id").asText(), Duration.ofSeconds(30));

        assertThat(ApiCalls.delete(mvc, first.get("id").asText())).isEqualTo(204);
        MvcResult again = ApiCalls.uploadRaw(mvc, "a.pdf", "application/pdf", pdf);

        assertThat(again.getResponse().getStatus()).isEqualTo(202);
        assertThat(ApiCalls.json(again).get("id").asText())
                .isNotEqualTo(first.get("id").asText());
    }

    private int count() {
        return jdbc.sql("SELECT count(*) FROM documents").query(Integer.class).single();
    }
}
