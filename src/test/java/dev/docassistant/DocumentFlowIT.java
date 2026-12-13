package dev.docassistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import dev.docassistant.documents.UploadStore;
import dev.docassistant.ingestion.IngestionQueue;
import dev.docassistant.support.ApiCalls;
import dev.docassistant.support.FakeModelGateway;
import dev.docassistant.support.PostgresIntegrationTest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The walking skeleton end to end against PostgreSQL+pgvector with a fake model: upload the committed
 * sample PDF, wait for ready, ask the known question, and get a citation of the right document and page.
 *
 * <p>The fake's bag-of-words vectors score a short question against a whole page much lower than a real
 * embedding model does (about 0.3 here), so this u1 flow runs with a relevance threshold of 0.2. The
 * production default (0.55) and its boundary are covered by {@code QuestionAnsweringTest} and {@code
 * QuestionFlowIT}; the live smoke check runs at the default against LM Studio.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = "answering.relevance-threshold=0.2")
class DocumentFlowIT extends PostgresIntegrationTest {

    static final Path SAMPLE = Path.of("samples", "skeleton-sample.pdf");
    static final String QUESTION = "When is the Aurora project launch date?";

    @Autowired
    MockMvc mvc;

    @Autowired
    FakeModelGateway gateway;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    IngestionQueue queue;

    @Autowired
    UploadStore uploads;

    @BeforeEach
    void setUp() throws Exception {
        ApiCalls.awaitIdle(queue, Duration.ofSeconds(30));
        jdbc.sql("DELETE FROM documents").update();
        gateway.reset();
        gateway.answerWith((system, user) -> "The Aurora project launch date is 14 March 2027 [S1].");
    }

    @AfterEach
    void resetGateway() {
        gateway.reset();
    }

    @Test
    void uploadBecomesReadyAndTheAnswerCitesPageTwo() throws Exception {
        JsonNode accepted = ApiCalls.upload(mvc, "skeleton-sample.pdf", Files.readAllBytes(SAMPLE));
        assertThat(accepted.get("status").asText()).isIn("pending", "processing", "ready");

        JsonNode ready = ApiCalls.awaitFinalStatus(mvc, accepted.get("id").asText(), Duration.ofSeconds(30));
        assertThat(ready.get("status").asText()).isEqualTo("ready");
        assertThat(ready.get("pageCount").asInt()).isEqualTo(3);
        // u3: the bytes waited in the upload store, the ready transaction wrote the chunk count, and the
        // temporary file is gone once the worker is done.
        assertThat(ready.get("chunkCount").asInt()).isEqualTo(3);
        ApiCalls.awaitIdle(queue, Duration.ofSeconds(30));
        assertThat(uploads.pathFor(java.util.UUID.fromString(accepted.get("id").asText())))
                .doesNotExist();
        assertThat(gateway.embedProfiles()).containsOnly(dev.docassistant.gateway.RetryProfile.INGESTION);

        MvcResult result = ApiCalls.ask(mvc, QUESTION);
        JsonNode answer = ApiCalls.json(result);

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(answer.get("answered").asBoolean()).isTrue();
        JsonNode citation = answer.get("citations").get(0);
        assertThat(citation.get("fileName").asText()).isEqualTo("skeleton-sample.pdf");
        assertThat(citation.get("page").asInt()).isEqualTo(2);
        assertThat(citation.get("documentId").asText())
                .isEqualTo(accepted.get("id").asText());
        assertThat(citation.get("excerpt").asText()).hasSizeLessThanOrEqualTo(200);
        assertThat(citation.has("score")).isFalse();
        assertThat(gateway.chatCalls()).isEqualTo(1);
    }

    @Test
    void storedChunksRecordTheirPageAndEmbeddingModel() throws Exception {
        JsonNode accepted = ApiCalls.upload(mvc, "skeleton-sample.pdf", Files.readAllBytes(SAMPLE));
        ApiCalls.awaitFinalStatus(mvc, accepted.get("id").asText(), Duration.ofSeconds(30));

        Integer auroraPage = jdbc.sql(
                        "SELECT min(page_number) FROM chunks WHERE text LIKE '%Aurora project launch date%'")
                .query(Integer.class)
                .single();
        assertThat(auroraPage).isEqualTo(2);
        assertThat(jdbc.sql("SELECT DISTINCT embedding_model FROM chunks")
                        .query(String.class)
                        .list())
                .containsExactly(FakeModelGateway.MODEL_NAME);
    }

    @Test
    void emptyLibraryAnswersNotFoundWithoutCallingTheChatModel() throws Exception {
        MvcResult result = ApiCalls.ask(mvc, QUESTION);
        JsonNode answer = ApiCalls.json(result);

        assertThat(answer.get("answered").asBoolean()).isFalse();
        assertThat(answer.get("answer").asText())
                .isEqualTo(dev.docassistant.answering.QuestionAnswering.NO_SEARCHABLE_MESSAGE);
        assertThat(answer.get("citations")).isEmpty();
        assertThat(gateway.chatCalls()).isZero();
        assertThat(gateway.embedQueryCalls()).isZero();
    }

    @Test
    void requestsWithoutTheKeyAreRejected() throws Exception {
        mvc.perform(post("/api/v1/questions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"q\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/documents/{id}", "00000000-0000-0000-0000-000000000000")
                        .header("X-API-Key", "wrong"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unknownDocumentIsNotFoundWithTheCatalogueCode() throws Exception {
        mvc.perform(get("/api/v1/documents/{id}", "00000000-0000-0000-0000-000000000000")
                        .header("X-API-Key", API_KEY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("DOCUMENT_NOT_FOUND"));
    }

    @Test
    void modelOutageDuringAQuestionIs503() throws Exception {
        JsonNode accepted = ApiCalls.upload(mvc, "skeleton-sample.pdf", Files.readAllBytes(SAMPLE));
        ApiCalls.awaitFinalStatus(mvc, accepted.get("id").asText(), Duration.ofSeconds(30));
        gateway.answerWith((system, user) -> {
            throw new dev.docassistant.gateway.ModelUnavailableException("down", null);
        });

        MvcResult result = ApiCalls.ask(mvc, QUESTION);

        assertThat(result.getResponse().getStatus()).isEqualTo(503);
        assertThat(ApiCalls.json(result).get("code").asText()).isEqualTo("LLM_UNAVAILABLE");
    }
}
