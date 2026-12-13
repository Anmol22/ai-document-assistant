package dev.docassistant.answering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.docassistant.documents.DocumentLibrary;
import dev.docassistant.gateway.ModelBusyException;
import dev.docassistant.gateway.ModelUnavailableException;
import dev.docassistant.index.KnowledgeIndex;
import dev.docassistant.index.RetrievedChunk;
import dev.docassistant.support.FakeModelGateway;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/** The endpoint over the real {@link QuestionAnswering}, with the model, index and library faked. */
@WebMvcTest(QuestionController.class)
@Import(QuestionControllerTest.Wiring.class)
class QuestionControllerTest {

    private static final UUID DOC = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final String SENTINEL = "SENTINEL-Q-u2";

    @TestConfiguration(proxyBeanMethods = false)
    static class Wiring {

        @Bean
        FakeModelGateway fakeModelGateway() {
            return new FakeModelGateway();
        }

        @Bean
        QuestionAnswering questionAnswering(FakeModelGateway gateway, KnowledgeIndex index, DocumentLibrary library) {
            return new QuestionAnswering(
                    gateway,
                    index,
                    library,
                    new PromptBuilder(),
                    new CitationAssembler(200),
                    AnsweringProperties.defaults());
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    FakeModelGateway gateway;

    @MockitoBean
    KnowledgeIndex index;

    @MockitoBean
    DocumentLibrary library;

    @BeforeEach
    void readyLibrary() {
        gateway.reset();
        when(library.allReadyIds()).thenReturn(Set.of(DOC));
        when(index.search(any(), anyInt(), any(), any()))
                .thenReturn(
                        List.of(new RetrievedChunk(UUID.randomUUID(), DOC, "a.pdf", 2, "Launch is in March.", 0.9)));
    }

    @Test
    void answersWithCitationsAndNoScore() throws Exception {
        gateway.answerWith((system, user) -> "In March [S1].");

        ask("{\"question\":\"When is the launch?\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answered").value(true))
                .andExpect(jsonPath("$.answer").value("In March [S1]."))
                .andExpect(jsonPath("$.citations[0].documentId").value(DOC.toString()))
                .andExpect(jsonPath("$.citations[0].page").value(2))
                .andExpect(jsonPath("$.citations[0].fileName").value("a.pdf"))
                .andExpect(jsonPath("$.citations[0].excerpt").value("Launch is in March."))
                .andExpect(jsonPath("$.citations[0].score").doesNotExist())
                .andExpect(jsonPath("$.score").doesNotExist())
                .andExpect(jsonPath("$.outcome").doesNotExist());
    }

    @Test
    void notFoundIsStillA200WithAnsweredFalse() throws Exception {
        gateway.answerWith((system, user) -> "NOT_FOUND");

        ask("{\"question\":\"Unrelated?\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answered").value(false))
                .andExpect(jsonPath("$.answer").value(QuestionAnswering.NOT_FOUND_MESSAGE))
                .andExpect(jsonPath("$.citations").isEmpty())
                .andExpect(jsonPath("$.reason").doesNotExist());
    }

    @Test
    void scopedQuestionPassesTheDocumentIdsThrough() throws Exception {
        UUID processing = UUID.randomUUID();
        when(library.existingIds(Set.of(processing))).thenReturn(Set.of(processing));
        when(library.readyIds(Set.of(processing))).thenReturn(Set.of());

        ask("{\"question\":\"q\",\"documentIds\":[\"" + processing + "\"]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answered").value(false))
                .andExpect(jsonPath("$.answer").value(QuestionAnswering.NO_SEARCHABLE_MESSAGE));
        assertThat(gateway.embedQueryCalls()).isZero();
    }

    @Test
    void blankQuestionIsInvalidQuestionNamingTheField() throws Exception {
        ask("{\"question\":\"   \"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_QUESTION"))
                .andExpect(jsonPath("$.detail").value("question must not be blank"));
        ask("{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_QUESTION"));
        assertThat(gateway.embedQueryCalls()).isZero();
    }

    @Test
    void overlongQuestionStatesTheLimit() throws Exception {
        ask("{\"question\":\"" + SENTINEL + "q".repeat(2001) + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_QUESTION"))
                .andExpect(jsonPath("$.detail").value("question must be at most 2000 characters"));
    }

    @Test
    void emptyDocumentIdsIsInvalidQuestion() throws Exception {
        ask("{\"question\":\"q\",\"documentIds\":[]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_QUESTION"))
                .andExpect(jsonPath("$.detail")
                        .value("documentIds must not be empty; omit the field to search everything"));
    }

    @Test
    void brokenJsonAndANonUuidIdAreMalformedRequestsWithoutAStackTrace() throws Exception {
        MvcResult broken = ask("{\"question\": " + SENTINEL)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"))
                .andReturn();
        MvcResult notUuid = ask("{\"question\":\"q\",\"documentIds\":[\"" + SENTINEL + "\"]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"))
                .andReturn();

        for (MvcResult result : List.of(broken, notUuid)) {
            assertThat(result.getResponse().getContentAsString())
                    .doesNotContain(SENTINEL)
                    .doesNotContain("Exception")
                    .doesNotContain("trace");
        }
    }

    @Test
    void unknownDocumentIdsAreListed() throws Exception {
        UUID unknown = UUID.fromString("99999999-9999-9999-9999-999999999999");
        when(library.existingIds(Set.of(DOC, unknown))).thenReturn(Set.of(DOC));

        ask("{\"question\":\"q\",\"documentIds\":[\"" + DOC + "\",\"" + unknown + "\"]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UNKNOWN_DOCUMENT_IDS"))
                .andExpect(jsonPath("$.unknownDocumentIds.length()").value(1))
                .andExpect(jsonPath("$.unknownDocumentIds[0]").value(unknown.toString()));
    }

    @Test
    void busyModelIs429WithRetryAfter() throws Exception {
        gateway.replyWith((system, user) -> {
            throw new ModelBusyException("busy");
        });

        ask("{\"question\":\"Anything?\"}")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "5"))
                .andExpect(jsonPath("$.code").value("LLM_BUSY"));
    }

    @Test
    void modelOutageIs503WithLlmUnavailable() throws Exception {
        gateway.embedQueryWith(text -> {
            throw new ModelUnavailableException(ModelUnavailableException.Kind.TIMEOUT, "down", null);
        });

        ask("{\"question\":\"Anything?\"}")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("LLM_UNAVAILABLE"))
                .andExpect(jsonPath("$.detail").value("The language model is unavailable. Try again later."));
    }

    private ResultActions ask(String json) throws Exception {
        return mvc.perform(post("/api/v1/questions")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }
}
