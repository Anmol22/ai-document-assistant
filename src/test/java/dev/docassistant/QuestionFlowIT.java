package dev.docassistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.docassistant.answering.QuestionAnswering;
import dev.docassistant.fixtures.TestPdfs;
import dev.docassistant.support.ApiCalls;
import dev.docassistant.support.FakeModelGateway;
import dev.docassistant.support.PostgresIntegrationTest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * u2 question flow end to end against PostgreSQL+pgvector, with the default relevance threshold (0.55) and a
 * fake model whose vectors are deterministic (AC1.4.1, AC1.4.4, AC1.5.1, AC1.5.2). Page texts and questions
 * share their words, so the fake's bag-of-words similarity is well above the threshold.
 */
@AutoConfigureMockMvc
class QuestionFlowIT extends PostgresIntegrationTest {

    private static final String QUESTION = "Aurora launch date fourteen March";

    @Autowired
    MockMvc mvc;

    @Autowired
    FakeModelGateway gateway;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void setUp() {
        jdbc.sql("DELETE FROM documents").update();
        gateway.reset();
        // Cites every source it was given, so the citations show exactly what was searched.
        gateway.answerWith((system, user) -> {
            List<String> labels = new ArrayList<>();
            for (int k = 1; user.contains("<source id=\"S" + k + "\">"); k++) {
                labels.add("S" + k);
            }
            return "The launch is in March [" + String.join(", ", labels) + "].";
        });
    }

    @AfterEach
    void resetGateway() {
        gateway.reset();
    }

    @Test
    void aScopedQuestionCitesOnlyTheChosenDocument() throws Exception {
        String a = upload("alpha.pdf", "Aurora launch date fourteen March alpha");
        String b = upload("bravo.pdf", "Aurora launch date fourteen March bravo");

        JsonNode scoped = ApiCalls.json(ApiCalls.ask(mvc, QUESTION, List.of(a)));
        JsonNode whole = ApiCalls.json(ApiCalls.ask(mvc, QUESTION));

        assertThat(scoped.get("answered").asBoolean()).isTrue();
        assertThat(documentIds(scoped)).containsOnly(a);
        assertThat(documentIds(whole)).contains(a, b);
    }

    @Test
    void aProcessingDocumentInTheFilterIsSkippedWithoutAnError() throws Exception {
        String a = upload("alpha.pdf", "Aurora launch date fourteen March alpha");
        UUID processing = insertDocument("processing");

        MvcResult mixed = ApiCalls.ask(mvc, QUESTION, List.of(a, processing.toString()));
        MvcResult onlyProcessing = ApiCalls.ask(mvc, QUESTION, List.of(processing.toString()));

        assertThat(mixed.getResponse().getStatus()).isEqualTo(200);
        assertThat(documentIds(ApiCalls.json(mixed))).containsOnly(a);
        assertThat(onlyProcessing.getResponse().getStatus()).isEqualTo(200);
        assertNoSearchable(ApiCalls.json(onlyProcessing));
    }

    @Test
    void anEmptyLibraryGivesTheNoSearchableAnswerWithoutAnyModelCall() throws Exception {
        MvcResult result = ApiCalls.ask(mvc, QUESTION);

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertNoSearchable(ApiCalls.json(result));
        assertThat(gateway.embedQueryCalls()).isZero();
        assertThat(gateway.chatCalls()).isZero();
    }

    @Test
    void aLibraryOfOnlyFailedDocumentsGivesTheSameAnswer() throws Exception {
        insertDocument("failed");
        insertDocument("failed");

        assertNoSearchable(ApiCalls.json(ApiCalls.ask(mvc, QUESTION)));
        assertThat(gateway.embedQueryCalls()).isZero();
    }

    @Test
    void anUnrelatedQuestionIsNotFoundWithoutAChatCall() throws Exception {
        upload("alpha.pdf", "Aurora launch date fourteen March alpha");

        JsonNode answer = ApiCalls.json(ApiCalls.ask(mvc, "Quarterly budget spreadsheet totals"));

        assertThat(answer.get("answered").asBoolean()).isFalse();
        assertThat(answer.get("answer").asText()).isEqualTo(QuestionAnswering.NOT_FOUND_MESSAGE);
        assertThat(gateway.embedQueryCalls()).isEqualTo(1);
        assertThat(gateway.chatCalls()).isZero();
    }

    @Test
    void unknownIdsAre400ListingThem() throws Exception {
        String a = upload("alpha.pdf", "Aurora launch date fourteen March alpha");
        UUID unknown = UUID.randomUUID();

        MvcResult result = ApiCalls.ask(mvc, QUESTION, List.of(a, unknown.toString()));

        assertThat(result.getResponse().getStatus()).isEqualTo(400);
        JsonNode problem = ApiCalls.json(result);
        assertThat(problem.get("code").asText()).isEqualTo("UNKNOWN_DOCUMENT_IDS");
        assertThat(problem.get("unknownDocumentIds").get(0).asText()).isEqualTo(unknown.toString());
        assertThat(gateway.embedQueryCalls()).isZero();
    }

    @Test
    void anOversizedBodyIsRejectedBeforeBinding() throws Exception {
        MvcResult result = ApiCalls.askRaw(mvc, "{\"question\":\"" + "q".repeat(70_000) + "\"}");

        assertThat(result.getResponse().getStatus()).isEqualTo(400);
        assertThat(ApiCalls.json(result).get("code").asText()).isEqualTo("MALFORMED_REQUEST");
        assertThat(gateway.embedQueryCalls()).isZero();
    }

    private String upload(String fileName, String text) throws Exception {
        JsonNode accepted = ApiCalls.upload(mvc, fileName, TestPdfs.pdf(List.of(text)));
        JsonNode ready = ApiCalls.awaitFinalStatus(mvc, accepted.get("id").asText(), Duration.ofSeconds(30));
        assertThat(ready.get("status").asText()).isEqualTo("ready");
        return accepted.get("id").asText();
    }

    private UUID insertDocument(String status) {
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.sql("""
                        INSERT INTO documents (id, file_name, content_hash, size_bytes, status, failure_reason,
                                               uploaded_at, updated_at)
                        VALUES (:id, 'x.pdf', :hash, 10, :status, :reason, :now, :now)
                        """)
                .param("id", id)
                // One hash per row: migration V2 allows one active document per content hash (u3 BR12.3).
                .param("hash", (id.toString().replace("-", "") + id.toString().replace("-", "")).substring(0, 64))
                .param("status", status)
                .param("reason", status.equals("failed") ? "UNREADABLE_PDF" : null)
                .param("now", now)
                .update();
        return id;
    }

    private static List<String> documentIds(JsonNode answer) {
        List<String> ids = new ArrayList<>();
        answer.get("citations")
                .forEach(citation -> ids.add(citation.get("documentId").asText()));
        return ids;
    }

    private static void assertNoSearchable(JsonNode answer) {
        assertThat(answer.get("answered").asBoolean()).isFalse();
        assertThat(answer.get("answer").asText()).isEqualTo(QuestionAnswering.NO_SEARCHABLE_MESSAGE);
        assertThat(answer.get("citations")).isEmpty();
    }
}
