package dev.docassistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.docassistant.fixtures.TestPdfs;
import dev.docassistant.gateway.ChatReply;
import dev.docassistant.gateway.ModelBusyException;
import dev.docassistant.gateway.ModelUnavailableException;
import dev.docassistant.ingestion.IngestionQueue;
import dev.docassistant.ingestion.StartupRecovery;
import dev.docassistant.support.ApiCalls;
import dev.docassistant.support.FakeModelGateway;
import dev.docassistant.support.PostgresIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * NFR8.1, NFR8.6, NFR8.10: runs upload, ingestion and every question outcome with unique sentinel strings, with
 * the root logger at DEBUG, then asserts that none of them reaches the log output or an error {@code detail}.
 */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class LogSafetyIT extends PostgresIntegrationTest {

    private static final String DOCUMENT_SENTINEL = "Quokkasentineldocument";
    private static final String QUESTION_SENTINEL = "Narwhalsentinelquestion";
    private static final String FILE_SENTINEL = "Axolotlsentinelfile";
    private static final String FAILING_SENTINEL = "Pangolinsentinelfailing";

    private static final String SENTINEL_Q = "SENTINEL-Q-u2";
    private static final String SENTINEL_C = "SENTINEL-C-u2";
    private static final String SENTINEL_R = "SENTINEL-R-u2";

    private static final String U3_FILE = "SENTINEL-FILENAME-7f3a.pdf";
    private static final String U3_TEXT = "SENTINEL-TEXT-91c2";

    @Autowired
    MockMvc mvc;

    @Autowired
    FakeModelGateway gateway;

    @Autowired
    JdbcClient jdbc;

    private final LoggingSystem logging = LoggingSystem.get(LogSafetyIT.class.getClassLoader());

    @Autowired
    IngestionQueue queue;

    @Autowired
    StartupRecovery recovery;

    @BeforeEach
    void setUp() throws Exception {
        ApiCalls.awaitIdle(queue, Duration.ofSeconds(30));
        logging.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.DEBUG);
        jdbc.sql("DELETE FROM documents").update();
        gateway.reset();
        // A real model may quote the sources: make the fake do so, to prove answers are not logged.
        gateway.answerWith((system, user) -> "The " + DOCUMENT_SENTINEL + " page says so [S1].");
    }

    @AfterEach
    void restore() {
        logging.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.INFO);
        gateway.reset();
    }

    @Test
    void sentinelsNeverAppearInTheLogs(CapturedOutput output) throws Exception {
        byte[] good = TestPdfs.pdf(List.of(
                "The " + DOCUMENT_SENTINEL + " report covers the harbour bridge.",
                "Second page with more " + DOCUMENT_SENTINEL + " detail about the bridge."));
        JsonNode accepted = ApiCalls.upload(mvc, FILE_SENTINEL + ".pdf", good);
        JsonNode ready = ApiCalls.awaitFinalStatus(mvc, accepted.get("id").asText(), Duration.ofSeconds(30));
        assertThat(ready.get("status").asText()).isEqualTo("ready");

        byte[] failing = TestPdfs.pdf(List.of(FAILING_SENTINEL + " " + FakeModelGateway.FAIL_EMBEDDING_MARKER));
        JsonNode failedUpload = ApiCalls.upload(mvc, FILE_SENTINEL + "-2.pdf", failing);
        JsonNode failed = ApiCalls.awaitFinalStatus(mvc, failedUpload.get("id").asText(), Duration.ofSeconds(30));
        assertThat(failed.get("failureReason").asText()).isEqualTo("EMBEDDING_UNAVAILABLE");

        // u3: bytes without the %PDF- signature are now refused at upload (415), so the unreadable case carries the
        // signature and nothing else a parser could use.
        byte[] unreadable = ("%PDF-1.7 not a pdf " + FAILING_SENTINEL).getBytes(StandardCharsets.UTF_8);
        JsonNode unreadableUpload = ApiCalls.upload(mvc, FILE_SENTINEL + "-3.pdf", unreadable);
        JsonNode unreadableStatus =
                ApiCalls.awaitFinalStatus(mvc, unreadableUpload.get("id").asText(), Duration.ofSeconds(30));
        assertThat(unreadableStatus.get("failureReason").asText()).isEqualTo("UNREADABLE_PDF");

        MvcResult answered = ApiCalls.ask(mvc, "The harbour bridge report covers " + QUESTION_SENTINEL);
        assertThat(answered.getResponse().getStatus()).isEqualTo(200);
        assertThat(ApiCalls.json(answered).get("answered").asBoolean()).isTrue();

        MvcResult rejected = ApiCalls.ask(mvc, QUESTION_SENTINEL + " " + "x".repeat(2100));
        assertThat(rejected.getResponse().getStatus()).isEqualTo(400);

        String logs = output.getAll();
        // The capture works: the pipeline's own events are there...
        assertThat(logs)
                .contains("ingestion.completed")
                .containsPattern("ingestion\\.chunked documentId="
                        + accepted.get("id").asText() + " chunks=\\d+ droppedEmptyChunks=\\d+")
                .contains("question.completed")
                .contains("ingestion.failed");
        // ...but no content ever is.
        assertThat(logs)
                .doesNotContain(DOCUMENT_SENTINEL)
                .doesNotContain(QUESTION_SENTINEL)
                .doesNotContain(FILE_SENTINEL)
                .doesNotContain(FAILING_SENTINEL)
                .doesNotContain(API_KEY);
    }

    @Test
    void everyU2OutcomeKeepsQuestionChunkAndReplyOutOfLogsAndDetails(CapturedOutput output) throws Exception {
        JsonNode accepted = ApiCalls.upload(
                mvc,
                "bridge.pdf",
                TestPdfs.pdf(List.of("Harbour bridge inspection report " + SENTINEL_C + " covers cables")));
        assertThat(ApiCalls.awaitFinalStatus(mvc, accepted.get("id").asText(), Duration.ofSeconds(30))
                        .get("status")
                        .asText())
                .isEqualTo("ready");
        String related = "Harbour bridge inspection report " + SENTINEL_Q + " cables";
        List<MvcResult> results = new ArrayList<>();

        gateway.answerWith((system, user) -> "Cables were replaced " + SENTINEL_R + " [S1].");
        MvcResult answered = record(results, ApiCalls.ask(mvc, related));
        assertThat(ApiCalls.json(answered).get("answered").asBoolean()).isTrue();

        MvcResult below = record(results, ApiCalls.ask(mvc, "Quarterly spreadsheet " + SENTINEL_Q + " totals"));
        assertThat(ApiCalls.json(below).get("answered").asBoolean()).isFalse();

        gateway.answerWith((system, user) -> SENTINEL_R + " NOT_FOUND");
        assertNotFound(record(results, ApiCalls.ask(mvc, related)));

        gateway.answerWith((system, user) -> SENTINEL_R + " [S9]");
        assertNotFound(record(results, ApiCalls.ask(mvc, related)));

        gateway.replyWith((system, user) -> new ChatReply(SENTINEL_R + " [S1] and then", Optional.of("length")));
        assertNotFound(record(results, ApiCalls.ask(mvc, related)));

        gateway.replyWith((system, user) -> {
            throw new ModelBusyException("busy " + SENTINEL_R);
        });
        assertThat(record(results, ApiCalls.ask(mvc, related)).getResponse().getStatus())
                .isEqualTo(429);

        gateway.embedQueryWith(text -> {
            throw new ModelUnavailableException(ModelUnavailableException.Kind.TIMEOUT, "down " + SENTINEL_R, null);
        });
        assertThat(record(results, ApiCalls.ask(mvc, related)).getResponse().getStatus())
                .isEqualTo(503);
        gateway.reset();

        List<MvcResult> rejections = List.of(
                ApiCalls.ask(mvc, "   "),
                ApiCalls.ask(mvc, SENTINEL_Q + "x".repeat(2001)),
                ApiCalls.ask(mvc, related, List.of()),
                ApiCalls.ask(mvc, related, List.of(UUID.randomUUID().toString())),
                ApiCalls.askRaw(mvc, "{\"question\": \"" + SENTINEL_Q),
                ApiCalls.ask(mvc, related, List.of(SENTINEL_Q)),
                ApiCalls.askRaw(mvc, "{\"question\":\"" + SENTINEL_Q + "x".repeat(70_000) + "\"}"));
        for (MvcResult rejection : rejections) {
            assertThat(rejection.getResponse().getStatus()).isEqualTo(400);
            results.add(rejection);
        }

        for (MvcResult result : results) {
            if (result.getResponse().getStatus() >= 400) {
                JsonNode detail = ApiCalls.json(result).get("detail");
                assertThat(detail == null ? "" : detail.asText())
                        .doesNotContain(SENTINEL_Q)
                        .doesNotContain(SENTINEL_C)
                        .doesNotContain(SENTINEL_R);
            }
        }
        String logs = output.getAll();
        assertThat(logs)
                .contains("retrieval.source")
                .contains("retrieval.below_threshold")
                .contains("reason=declined")
                .contains("reason=no_valid_label")
                .contains("reason=truncated")
                .contains("question.failed step=chat_queue kind=busy")
                .contains("question.failed step=embedding kind=timeout")
                .contains("question.rejected code=INVALID_QUESTION")
                .contains("question.rejected code=UNKNOWN_DOCUMENT_IDS")
                .contains("code=MALFORMED_REQUEST");
        assertThat(logs)
                .doesNotContain(SENTINEL_Q)
                .doesNotContain(SENTINEL_C)
                .doesNotContain(SENTINEL_R)
                .doesNotContain(API_KEY);
    }

    /**
     * u3 (BR15.5; NFR8.11, NFR8.15; observability-design §2): the file name and the document text never reach a
     * log line or an error body on any lifecycle path.
     */
    @Test
    void everyU3LifecyclePathKeepsTheFileNameAndTextOutOfLogsAndBodies(CapturedOutput output) throws Exception {
        List<MvcResult> bodies = new ArrayList<>();

        // Accepted, then ready.
        byte[] good = TestPdfs.pdf(List.of("The reading room plan " + U3_TEXT + " covers lighting."));
        JsonNode accepted = ApiCalls.upload(mvc, U3_FILE, good);
        assertThat(ApiCalls.awaitFinalStatus(mvc, accepted.get("id").asText(), Duration.ofSeconds(30))
                        .get("status")
                        .asText())
                .isEqualTo("ready");

        // A duplicate rejection.
        MvcResult duplicate = ApiCalls.uploadRaw(mvc, U3_FILE, "application/pdf", good);
        assertThat(duplicate.getResponse().getStatus()).isEqualTo(409);
        bodies.add(duplicate);

        // An unsupported type and an empty upload.
        MvcResult unsupported =
                ApiCalls.uploadRaw(mvc, U3_FILE, "application/pdf", ("PK " + U3_TEXT).getBytes(StandardCharsets.UTF_8));
        assertThat(unsupported.getResponse().getStatus()).isEqualTo(415);
        bodies.add(unsupported);
        MvcResult empty = ApiCalls.uploadRaw(mvc, U3_FILE, "application/pdf", new byte[0]);
        assertThat(empty.getResponse().getStatus()).isEqualTo(400);
        bodies.add(empty);

        // A limit failure: more pages than the default 2,000-page limit, the first one carrying the text.
        List<String> pages = new ArrayList<>();
        pages.add("Over the page limit " + U3_TEXT);
        for (int i = 0; i < 2_000; i++) {
            pages.add(null);
        }
        JsonNode tooLong = ApiCalls.upload(mvc, U3_FILE, TestPdfs.pdf(pages));
        assertThat(ApiCalls.awaitFinalStatus(mvc, tooLong.get("id").asText(), Duration.ofSeconds(60))
                        .get("failureReason")
                        .asText())
                .isEqualTo("UNREADABLE_PDF");

        // A deletion during processing.
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        gateway.onEmbed((call, texts) -> {
            if (texts.stream().anyMatch(text -> text.contains("Deletion"))) {
                entered.countDown();
                release.await(30, TimeUnit.SECONDS);
            }
        });
        JsonNode deleting = ApiCalls.upload(
                mvc, U3_FILE, TestPdfs.pdf(List.of("Deletion during processing " + U3_TEXT + " page.")));
        try {
            assertThat(entered.await(30, TimeUnit.SECONDS)).isTrue();
            assertThat(ApiCalls.delete(mvc, deleting.get("id").asText())).isEqualTo(204);
        } finally {
            release.countDown();
        }
        ApiCalls.awaitIdle(queue, Duration.ofSeconds(30));
        gateway.reset();

        // Startup recovery over an unfinished document named with the sentinel.
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.sql("""
                        INSERT INTO documents (id, file_name, content_hash, size_bytes, status, uploaded_at, updated_at)
                        VALUES (:id, :name, :hash, 10, 'processing', :now, :now)
                        """)
                .param("id", UUID.randomUUID())
                .param("name", U3_FILE)
                .param("hash", "e".repeat(64))
                .param("now", now)
                .update();
        recovery.recover();

        String logs = output.getAll();
        assertThat(logs)
                .contains("document.accepted")
                .contains("document.rejected code=DUPLICATE_DOCUMENT")
                .contains("document.rejected code=UNSUPPORTED_MEDIA_TYPE")
                .contains("ingestion.failed")
                .contains("limit=pages")
                .contains("document.deleted")
                .contains("ingestion.cancelled")
                .contains("recovery.interrupted count=1");
        assertThat(logs).doesNotContain(U3_FILE).doesNotContain(U3_TEXT).doesNotContain(API_KEY);
        for (MvcResult body : bodies) {
            assertThat(body.getResponse().getContentAsString())
                    .doesNotContain(U3_FILE)
                    .doesNotContain(U3_TEXT);
        }
    }

    /**
     * u4 (BR17.3, BR17.6; NFR8.16 to NFR8.19): a question, an ingestion, a 401, a malformed body, a wrong method, an
     * unknown path and a forced unexpected exception, with markers for the question, the document text, the file
     * name, the key and the exception message. No captured line holds a marker, and each request's own lines carry
     * its request ID.
     */
    @Test
    void everyU4FlowKeepsMarkersOutOfTheLogsAndCarriesTheRequestId(CapturedOutput output) throws Exception {
        String question = "U4QUESTIONMARKER";
        String text = "U4DOCUMENTMARKER";
        String file = "U4FILEMARKER.pdf";
        String wrongKey = "U4KEYMARKER";
        String exception = "U4EXCEPTIONMARKER";

        MvcResult upload = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(
                                "/api/v1/documents")
                        .file(new org.springframework.mock.web.MockMultipartFile(
                                "file",
                                file,
                                "application/pdf",
                                TestPdfs.pdf(List.of("Harbour bridge " + text + " cables."))))
                        .header("X-API-Key", API_KEY)
                        .header("X-Request-Id", "u4-ingest"))
                .andReturn();
        assertThat(upload.getResponse().getStatus()).isEqualTo(202);
        String id = ApiCalls.json(upload).get("id").asText();
        assertThat(ApiCalls.awaitFinalStatus(mvc, id, Duration.ofSeconds(30))
                        .get("status")
                        .asText())
                .isEqualTo("ready");

        send(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/questions")
                .header("X-API-Key", API_KEY)
                .header("X-Request-Id", "u4-question")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content("{\"question\":\"Harbour bridge " + text + " " + question + "\"}"));
        send(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/documents")
                .header("X-API-Key", wrongKey)
                .header("X-Request-Id", "u4-401"));
        send(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/questions")
                .header("X-API-Key", API_KEY)
                .header("X-Request-Id", "u4-malformed")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content("{\"question\": " + question));
        send(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/v1/questions")
                .header("X-API-Key", API_KEY)
                .header("X-Request-Id", "u4-method"));
        send(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/nothing-here")
                .header("X-API-Key", API_KEY)
                .header("X-Request-Id", "u4-unknown"));
        gateway.embedQueryWith(t -> {
            throw new IllegalStateException(exception + " " + t);
        });
        MvcResult forced =
                send(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/questions")
                        .header("X-API-Key", API_KEY)
                        .header("X-Request-Id", "u4-forced")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Harbour bridge " + text + " " + question + "\"}"));
        assertThat(forced.getResponse().getStatus()).isEqualTo(500);
        gateway.reset();

        String logs = output.getAll();
        assertThat(logs)
                .doesNotContain(question)
                .doesNotContain(text)
                .doesNotContain(file)
                .doesNotContain("U4FILEMARKER")
                .doesNotContain(wrongKey)
                .doesNotContain(exception)
                .doesNotContain(API_KEY);
        assertLineHasId(logs, "request.unauthorized", "u4-401");
        assertLineHasId(logs, "request.rejected code=MALFORMED_REQUEST", "u4-malformed");
        assertLineHasId(logs, "request.rejected code=METHOD_NOT_ALLOWED", "u4-method");
        assertLineHasId(logs, "request.rejected code=NOT_FOUND", "u4-unknown");
        assertLineHasId(logs, "request.error requestId=u4-forced", "u4-forced");
        assertLineHasId(logs, "question.completed", "u4-question");
        assertLineHasId(logs, "document.accepted", "u4-ingest");
    }

    private MvcResult send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request)
            throws Exception {
        return mvc.perform(request).andReturn();
    }

    /** Every log line holding {@code event} that was written for the request {@code id} shows that ID. */
    private static void assertLineHasId(String logs, String event, String id) {
        List<String> lines = logs.lines().filter(line -> line.contains(event)).toList();
        assertThat(lines).as(event).isNotEmpty();
        assertThat(lines).as(event).anySatisfy(line -> assertThat(line).contains("[" + id + "]"));
    }

    private static MvcResult record(List<MvcResult> results, MvcResult result) {
        results.add(result);
        return result;
    }

    private static void assertNotFound(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode answer = ApiCalls.json(result);
        assertThat(answer.get("answered").asBoolean()).isFalse();
        assertThat(answer.get("answer").asText()).doesNotContain(SENTINEL_R);
    }
}
