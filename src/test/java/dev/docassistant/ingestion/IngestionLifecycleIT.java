package dev.docassistant.ingestion;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.docassistant.documents.UploadStore;
import dev.docassistant.fixtures.TestPdfs;
import dev.docassistant.gateway.ModelUnavailableException;
import dev.docassistant.index.KnowledgeIndex;
import dev.docassistant.support.ApiCalls;
import dev.docassistant.support.FakeModelGateway;
import dev.docassistant.support.PostgresIntegrationTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The document lifecycle end to end with a latch-controlled fake gateway (AC2.6-AC2.9, AC3.2, AC3.3; BR13.2,
 * BR13.3, BR15.3, BR15.4; NFR1.8, NFR5.7, NFR6.8-NFR6.11). Pages are limited to 3 and embedding batches hold 2
 * texts, so a small PDF exercises the page limit and several batches.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = {"ingestion.max-pages=3", "gateway.embedding-batch-size=2"})
class IngestionLifecycleIT extends PostgresIntegrationTest {

    private static final Duration WAIT = Duration.ofSeconds(30);

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    FakeModelGateway gateway;

    @Autowired
    IngestionQueue queue;

    @Autowired
    UploadStore uploads;

    @Autowired
    KnowledgeIndex index;

    private final List<CountDownLatch> releases = new ArrayList<>();
    private final ExecutorService racers = Executors.newFixedThreadPool(2);

    @BeforeEach
    void clean() throws Exception {
        ApiCalls.awaitIdle(queue, WAIT);
        jdbc.sql("DELETE FROM documents").update();
        gateway.reset();
    }

    @AfterEach
    void releaseEverything() throws Exception {
        releases.forEach(CountDownLatch::countDown);
        gateway.reset();
        racers.shutdownNow();
        ApiCalls.awaitIdle(queue, WAIT);
    }

    @Test
    void atConcurrencyOneTheSecondUploadStaysPendingUntilTheFirstEnds() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = release();
        blockWhenMentioned("Alphaholder", entered, release);

        String first = upload("Alphaholder", 1);
        assertThat(entered.await(30, TimeUnit.SECONDS)).isTrue();
        String second = upload("Bravowaiter", 1);

        assertThat(statusOf(first)).isEqualTo("processing");
        assertThat(statusOf(second)).isEqualTo("pending");
        assertThat(queue.status().queued()).isEqualTo(1);
        assertThat(queue.status().active()).isEqualTo(1);

        release.countDown();
        assertThat(finalStatus(first)).isEqualTo("ready");
        assertThat(finalStatus(second)).isEqualTo("ready");
    }

    @Test
    void aDocumentDeletedWhilePendingIsNeverProcessedAndLeavesNoFile() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = release();
        blockWhenMentioned("Charlieholder", entered, release);
        String holder = upload("Charlieholder", 1);
        assertThat(entered.await(30, TimeUnit.SECONDS)).isTrue();
        String waiting = upload("Deltadeleted", 1);

        assertThat(ApiCalls.delete(mvc, waiting)).isEqualTo(204);
        release.countDown();
        assertThat(finalStatus(holder)).isEqualTo("ready");
        ApiCalls.awaitIdle(queue, WAIT);

        assertThat(gateway.embedCallsMentioning("Deltadeleted")).isZero();
        assertThat(ApiCalls.status(mvc, waiting).get("code").asText()).isEqualTo("DOCUMENT_NOT_FOUND");
        assertThat(uploads.pathFor(UUID.fromString(waiting))).doesNotExist();
    }

    @Test
    void aDocumentDeletedDuringEmbeddingStopsWithinOneBatchAndIsNeverSearchable() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = release();
        AtomicInteger calls = new AtomicInteger();
        gateway.onEmbed((call, texts) -> {
            if (mentions(texts, "Echodeleted") && calls.incrementAndGet() == 2) {
                entered.countDown();
                release.await(30, TimeUnit.SECONDS);
            }
        });
        // Three long pages: about nine chunks, so five batches of two.
        String id = upload("Echodeleted", 3, 2_500);
        assertThat(entered.await(30, TimeUnit.SECONDS)).isTrue();

        assertThat(ApiCalls.delete(mvc, id)).isEqualTo(204);
        release.countDown();
        ApiCalls.awaitIdle(queue, WAIT);

        assertThat(calls).hasValue(2);
        assertThat(ApiCalls.status(mvc, id).get("code").asText()).isEqualTo("DOCUMENT_NOT_FOUND");
        assertThat(chunks(id)).isZero();
        assertThat(index.search(
                        FakeModelGateway.vector("Echodeleted reading room", 768), 10, Set.of(UUID.fromString(id))))
                .isEmpty();
        assertThat(uploads.pathFor(UUID.fromString(id))).doesNotExist();
    }

    @Test
    void aDeleteRacingTheReadyTransactionNeverLeavesAReadyDocumentWithoutChunks() throws Exception {
        for (int round = 0; round < 20; round++) {
            CountDownLatch entered = new CountDownLatch(1);
            CountDownLatch release = release();
            blockWhenMentioned("Foxtrotracer", entered, release);
            String id = upload("Foxtrotracer", 1);
            assertThat(entered.await(30, TimeUnit.SECONDS)).isTrue();

            CountDownLatch go = new CountDownLatch(1);
            Future<?> releaser = racers.submit(() -> {
                go.await();
                release.countDown();
                return null;
            });
            Future<Integer> deleter = racers.submit(() -> {
                go.await();
                return ApiCalls.delete(mvc, id);
            });
            go.countDown();
            releaser.get(30, TimeUnit.SECONDS);
            assertThat(deleter.get(30, TimeUnit.SECONDS)).isEqualTo(204);
            ApiCalls.awaitIdle(queue, WAIT);

            assertThat(readyWithoutChunks()).isZero();
            assertThat(chunks(id)).isZero();
            assertThat(jdbc.sql("SELECT count(*) FROM documents")
                            .query(Integer.class)
                            .single())
                    .isZero();
        }
    }

    @Test
    void anEmbeddingOutageFailsTheDocumentWithoutChunksAndTheNextOneBecomesReady() throws Exception {
        gateway.onEmbed((call, texts) -> {
            if (mentions(texts, "Golfoutage")) {
                throw new ModelUnavailableException(
                        ModelUnavailableException.Kind.HTTP_STATUS, "503 after retries", null);
            }
        });

        String failing = upload("Golfoutage", 1);
        JsonNode failed = ApiCalls.awaitFinalStatus(mvc, failing, WAIT);
        String next = upload("Hotelhealthy", 1);

        assertThat(failed.get("status").asText()).isEqualTo("failed");
        assertThat(failed.get("failureReason").asText()).isEqualTo("EMBEDDING_UNAVAILABLE");
        assertThat(chunks(failing)).isZero();
        assertThat(finalStatus(next)).isEqualTo("ready");
    }

    @Test
    void aPdfOverThePageLimitFailsUnreadableAndTheNextOneBecomesReady() throws Exception {
        String tooLong = upload("Indiapages", 4);
        JsonNode failed = ApiCalls.awaitFinalStatus(mvc, tooLong, WAIT);
        String next = upload("Julietshort", 2);

        assertThat(failed.get("failureReason").asText()).isEqualTo("UNREADABLE_PDF");
        assertThat(gateway.embedCallsMentioning("Indiapages")).isZero();
        JsonNode ready = ApiCalls.awaitFinalStatus(mvc, next, WAIT);
        assertThat(ready.get("status").asText()).isEqualTo("ready");
        assertThat(ready.get("pageCount").asInt()).isEqualTo(2);
        assertThat(ready.get("chunkCount").asInt()).isEqualTo(2);
    }

    @Test
    void the202ArrivesWhileTheDocumentIsStillPendingOrProcessing() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = release();
        blockWhenMentioned("Kiloblocked", entered, release);

        MvcResult result = ApiCalls.uploadRaw(mvc, "kilo.pdf", "application/pdf", pdf("Kiloblocked", 1, 0));
        String id = ApiCalls.json(result).get("id").asText();

        assertThat(result.getResponse().getStatus()).isEqualTo(202);
        assertThat(ApiCalls.json(result).get("status").asText()).isIn("pending", "processing");
        assertThat(entered.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(statusOf(id)).isEqualTo("processing");
        release.countDown();
        assertThat(finalStatus(id)).isEqualTo("ready");
    }

    @Test
    void theTemporaryFileIsGoneAfterReadyFailedAndDeleted() throws Exception {
        gateway.onEmbed((call, texts) -> {
            if (mentions(texts, "Limafailing")) {
                throw new ModelUnavailableException("down", null);
            }
        });
        String ready = upload("Mikeready", 1);
        String failed = upload("Limafailing", 1);
        String deleted = upload("Novemberdeleted", 1);
        finalStatus(ready);
        finalStatus(failed);
        assertThat(ApiCalls.delete(mvc, deleted)).isEqualTo(204);
        ApiCalls.awaitIdle(queue, WAIT);

        for (String id : List.of(ready, failed, deleted)) {
            assertThat(uploads.pathFor(UUID.fromString(id))).doesNotExist();
        }
    }

    private CountDownLatch release() {
        CountDownLatch release = new CountDownLatch(1);
        releases.add(release);
        return release;
    }

    private void blockWhenMentioned(String marker, CountDownLatch entered, CountDownLatch release) {
        gateway.onEmbed((call, texts) -> {
            if (mentions(texts, marker)) {
                entered.countDown();
                release.await(30, TimeUnit.SECONDS);
            }
        });
    }

    private static boolean mentions(List<String> texts, String marker) {
        return texts.stream().anyMatch(text -> text.contains(marker));
    }

    private String upload(String marker, int pages) throws Exception {
        return upload(marker, pages, 0);
    }

    private String upload(String marker, int pages, int charsPerPage) throws Exception {
        return ApiCalls.upload(mvc, marker + ".pdf", pdf(marker, pages, charsPerPage))
                .get("id")
                .asText();
    }

    /** {@code pages} pages that all mention the marker; long pages repeat a sentence up to the length. */
    private static byte[] pdf(String marker, int pages, int charsPerPage) {
        List<String> texts = new ArrayList<>();
        for (int page = 1; page <= pages; page++) {
            StringBuilder text = new StringBuilder(marker + " page " + page + " about the reading room.");
            int sentence = 0;
            while (text.length() < charsPerPage) {
                text.append('\n')
                        .append(marker)
                        .append(" sentence ")
                        .append(++sentence)
                        .append(" describes the public renovation plan in plain words.");
            }
            texts.add(text.toString());
        }
        return TestPdfs.pdf(texts);
    }

    private String statusOf(String id) throws Exception {
        return ApiCalls.status(mvc, id).get("status").asText();
    }

    private String finalStatus(String id) throws Exception {
        return ApiCalls.awaitFinalStatus(mvc, id, WAIT).get("status").asText();
    }

    private int chunks(String id) {
        return jdbc.sql("SELECT count(*) FROM chunks WHERE document_id = :id")
                .param("id", UUID.fromString(id))
                .query(Integer.class)
                .single();
    }

    private int readyWithoutChunks() {
        return jdbc.sql("""
                        SELECT count(*) FROM documents d
                        WHERE d.status = 'ready' AND NOT EXISTS (SELECT 1 FROM chunks c WHERE c.document_id = d.id)
                        """).query(Integer.class).single();
    }
}
