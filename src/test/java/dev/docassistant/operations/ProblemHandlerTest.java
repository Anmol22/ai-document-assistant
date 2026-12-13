package dev.docassistant.operations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.docassistant.documents.DocumentNotFoundException;
import dev.docassistant.gateway.ModelBusyException;
import dev.docassistant.gateway.ModelUnavailableException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

@ExtendWith(OutputCaptureExtension.class)
@WebMvcTest(controllers = ProblemHandlerTest.ThrowingController.class)
@Import(ProblemHandlerTest.ThrowingController.class)
class ProblemHandlerTest {

    static final String SENTINEL = "SECRET-QUESTION-TEXT-7f3a";
    static final UUID UNKNOWN = UUID.fromString("00000000-0000-0000-0000-0000000000aa");

    @Autowired
    MockMvc mvc;

    /** Stands in for the u2 exceptions that override the detail and add a property. */
    static class TestCatalogueException extends CatalogueException {
        TestCatalogueException(ErrorCode code, String detail, Map<String, Object> properties) {
            super(code, "failed for " + SENTINEL, null, detail, properties);
        }
    }

    record Body(@NotBlank String question, List<UUID> ids) {}

    @RestController
    static class ThrowingController {

        @GetMapping("/test/llm")
        String llm() {
            throw new ModelUnavailableException(
                    "chat failed for " + SENTINEL, new IllegalStateException("cause " + SENTINEL));
        }

        @GetMapping("/test/busy")
        String busy() {
            throw new ModelBusyException("busy for " + SENTINEL);
        }

        @GetMapping("/test/missing")
        String missing() {
            throw new DocumentNotFoundException(UUID.fromString("00000000-0000-0000-0000-000000000001"));
        }

        @GetMapping("/test/invalid")
        String invalid() {
            throw new TestCatalogueException(
                    ErrorCode.INVALID_QUESTION, "question must be at most 2000 characters", Map.of());
        }

        @GetMapping("/test/unknown")
        String unknown() {
            throw new TestCatalogueException(
                    ErrorCode.UNKNOWN_DOCUMENT_IDS, null, Map.of("unknownDocumentIds", List.of(UNKNOWN)));
        }

        @GetMapping("/test/typed/{id}")
        String typed(@PathVariable UUID id) {
            return id.toString();
        }

        @PostMapping("/test/body")
        String body(@Valid @RequestBody Body body) {
            return "ok";
        }

        @GetMapping("/test/too-large")
        String tooLarge() {
            throw new MaxUploadSizeExceededException(-1, new IllegalStateException(FILE_SENTINEL));
        }

        @PostMapping(value = "/test/part", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
        String part(@RequestPart("file") MultipartFile file) {
            return "ok";
        }

        @PostMapping(value = "/test/other-part", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
        String otherPart(@RequestPart("metadata") MultipartFile metadata) {
            return "ok";
        }

        @GetMapping("/test/catalogue/{code}")
        String catalogue(@PathVariable ErrorCode code) {
            throw new TestCatalogueException(code, null, Map.of());
        }

        @GetMapping("/test/duplicate")
        String duplicate() {
            throw new TestCatalogueException(ErrorCode.DUPLICATE_DOCUMENT, null, Map.of("existingDocumentId", UNKNOWN));
        }

        @GetMapping("/test/boom")
        String boom() {
            IllegalStateException failure = new IllegalStateException(
                    "unexpected for " + SENTINEL, new IllegalArgumentException("cause " + SENTINEL));
            failure.addSuppressed(new IllegalStateException("suppressed " + SENTINEL));
            throw failure;
        }

        @PostMapping("/test/post-only")
        String postOnly() {
            return "ok";
        }
    }

    static final String FILE_SENTINEL = "SENTINEL-FILENAME-7f3a.pdf";

    @Test
    void containerSizeRejectionIs413NamingTheConfiguredLimit() throws Exception {
        MvcResult result = mvc.perform(get("/test/too-large"))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("FILE_TOO_LARGE"))
                .andExpect(jsonPath("$.status").value(413))
                .andExpect(jsonPath("$.detail").value("The file is larger than the 50 MB limit."))
                .andReturn();

        assertThat(result.getResponse().getContentAsString()).doesNotContain(FILE_SENTINEL);
    }

    @Test
    void theFileTooLargeDetailNamesWholeMegabytesOrBytes() {
        assertThat(ProblemHandler.fileTooLargeDetail(DataSize.ofMegabytes(1)))
                .isEqualTo("The file is larger than the 1 MB limit.");
        assertThat(ProblemHandler.fileTooLargeDetail(DataSize.ofBytes(1500)))
                .isEqualTo("The file is larger than the 1500 bytes limit.");
    }

    @Test
    void aMissingFilePartIsMissingFileAndAnyOtherPartIsMalformed() throws Exception {
        MockMultipartFile other = new MockMultipartFile("other", FILE_SENTINEL, "application/pdf", new byte[] {1});
        mvc.perform(multipart("/test/part").file(other))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MISSING_FILE"))
                .andExpect(jsonPath("$.detail").value(ErrorCode.MISSING_FILE.detail()));
        mvc.perform(multipart("/test/other-part").file(other))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void theNewUploadCodesRenderTheirStatusAndFixedTexts() throws Exception {
        for (ErrorCode code : List.of(
                ErrorCode.MISSING_FILE,
                ErrorCode.EMPTY_UPLOAD,
                ErrorCode.FILE_TOO_LARGE,
                ErrorCode.UNSUPPORTED_MEDIA_TYPE,
                ErrorCode.INTERNAL_ERROR)) {
            MvcResult result = mvc.perform(get("/test/catalogue/{code}", code.name()))
                    .andExpect(status().is(code.status()))
                    .andExpect(jsonPath("$.code").value(code.name()))
                    .andExpect(jsonPath("$.title").value(code.title()))
                    .andExpect(jsonPath("$.detail").value(code.detail()))
                    .andReturn();
            assertThat(result.getResponse().getContentAsString())
                    .doesNotContain(SENTINEL)
                    .doesNotContain(FILE_SENTINEL);
        }
        assertThat(ErrorCode.UNSUPPORTED_MEDIA_TYPE.status()).isEqualTo(415);
        assertThat(ErrorCode.INTERNAL_ERROR.status()).isEqualTo(500);
    }

    @Test
    void duplicateDocumentIs409WithTheExistingId() throws Exception {
        mvc.perform(get("/test/duplicate"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_DOCUMENT"))
                .andExpect(jsonPath("$.existingDocumentId").value(UNKNOWN.toString()));
    }

    @Test
    void modelUnavailableIs503ProblemDetailsWithTheCode() throws Exception {
        mvc.perform(get("/test/llm"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("LLM_UNAVAILABLE"))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.title").value(ErrorCode.LLM_UNAVAILABLE.title()))
                .andExpect(jsonPath("$.detail").value("The language model is unavailable. Try again later."))
                .andExpect(jsonPath("$.type").value("urn:docassistant:problem:llm-unavailable"))
                .andExpect(header().doesNotExist("Retry-After"));
    }

    @Test
    void modelBusyIs429WithRetryAfterFiveSeconds() throws Exception {
        mvc.perform(get("/test/busy"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "5"))
                .andExpect(jsonPath("$.code").value("LLM_BUSY"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.detail").value(ErrorCode.LLM_BUSY.detail()));
    }

    @Test
    void documentNotFoundIs404ProblemDetailsWithTheCode() throws Exception {
        mvc.perform(get("/test/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("DOCUMENT_NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value(ErrorCode.DOCUMENT_NOT_FOUND.detail()));
    }

    @Test
    void invalidQuestionCarriesTheLimitDetail() throws Exception {
        mvc.perform(get("/test/invalid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_QUESTION"))
                .andExpect(jsonPath("$.detail").value("question must be at most 2000 characters"));
    }

    @Test
    void unknownDocumentIdsCarriesTheIdsAsAProperty() throws Exception {
        mvc.perform(get("/test/unknown"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UNKNOWN_DOCUMENT_IDS"))
                .andExpect(jsonPath("$.detail").value(ErrorCode.UNKNOWN_DOCUMENT_IDS.detail()))
                .andExpect(jsonPath("$.unknownDocumentIds[0]").value(UNKNOWN.toString()));
    }

    @Test
    void unreadableJsonIsMalformedRequest() throws Exception {
        mvc.perform(post("/test/body").contentType(MediaType.APPLICATION_JSON).content("{\"question\": " + SENTINEL))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"))
                .andExpect(jsonPath("$.detail").value(ErrorCode.MALFORMED_REQUEST.detail()));
    }

    @Test
    void aWronglyTypedValueIsMalformedRequest() throws Exception {
        mvc.perform(post("/test/body")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"q\",\"ids\":[\"" + SENTINEL + "\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        mvc.perform(get("/test/typed/not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void beanValidationFailureIsInvalidQuestionNamingTheField() throws Exception {
        mvc.perform(post("/test/body").contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_QUESTION"))
                .andExpect(jsonPath("$.detail").value("question must not be blank"));
    }

    @Test
    void responseNeverCarriesTheExceptionMessageStackTraceOrClassName() throws Exception {
        List<MvcResult> results = List.of(
                mvc.perform(get("/test/llm")).andReturn(),
                mvc.perform(get("/test/busy")).andReturn(),
                mvc.perform(get("/test/invalid")).andReturn(),
                mvc.perform(get("/test/unknown")).andReturn(),
                mvc.perform(post("/test/body")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"question\": " + SENTINEL))
                        .andReturn(),
                mvc.perform(post("/test/body")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"question\":\"q\",\"ids\":[\"" + SENTINEL + "\"]}"))
                        .andReturn());

        for (MvcResult result : results) {
            assertThat(result.getResponse().getContentAsString())
                    .doesNotContain(SENTINEL)
                    .doesNotContain("Exception")
                    .doesNotContain("trace")
                    .doesNotContain("at dev.docassistant");
        }
    }

    @Test
    void problemJsonForAFilterMatchesTheRenderedShape() throws Exception {
        JsonNode json = new ObjectMapper().readTree(ProblemHandler.problemJson(ErrorCode.MALFORMED_REQUEST));

        assertThat(json.get("code").asText()).isEqualTo("MALFORMED_REQUEST");
        assertThat(json.get("status").asInt()).isEqualTo(400);
        assertThat(json.get("title").asText()).isEqualTo(ErrorCode.MALFORMED_REQUEST.title());
        assertThat(json.get("detail").asText()).isEqualTo(ErrorCode.MALFORMED_REQUEST.detail());
        assertThat(json.get("type").asText()).isEqualTo("urn:docassistant:problem:malformed-request");
    }

    // --- u4: NOT_FOUND, METHOD_NOT_ALLOWED, the catch-all and the request ID (BR19.1 to BR19.4) ---------------

    @Test
    void aPathWithNoEndpointIsNotFoundInTheStandardBody() throws Exception {
        MvcResult result = mvc.perform(get("/test/does-not-exist"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.title").value(ErrorCode.NOT_FOUND.title()))
                .andExpect(jsonPath("$.detail").value(ErrorCode.NOT_FOUND.detail()))
                .andExpect(jsonPath("$.type").value("urn:docassistant:problem:not-found"))
                .andExpect(jsonPath("$.instance").value("/test/does-not-exist"))
                .andReturn();

        assertThat(result.getResponse().getHeader("X-Request-Id")).isEqualTo(ApiCallsJson.field(result, "requestId"));
    }

    @Test
    void aKnownPathWithAnUnsupportedMethodIsMethodNotAllowedWithAnAllowHeader() throws Exception {
        mvc.perform(get("/test/post-only"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", "POST"))
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"))
                .andExpect(jsonPath("$.status").value(405))
                .andExpect(jsonPath("$.detail").value(ErrorCode.METHOD_NOT_ALLOWED.detail()))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    void anUnsupportedContentTypeIsAMalformedRequestNotSpringsDefaultBody() throws Exception {
        mvc.perform(post("/test/body").contentType(MediaType.TEXT_PLAIN).content("plain " + SENTINEL))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    void anUnmappedExceptionIsInternalErrorAndNeitherBodyNorLogHoldItsMessage(CapturedOutput output) throws Exception {
        MvcResult result = mvc.perform(get("/test/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.detail").value(ErrorCode.INTERNAL_ERROR.detail()))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        String requestId = result.getResponse().getHeader("X-Request-Id");
        assertThat(body)
                .doesNotContain(SENTINEL)
                .doesNotContain("IllegalStateException")
                .doesNotContain("at dev.docassistant")
                .contains(requestId);
        String logs = output.getAll();
        assertThat(logs)
                .doesNotContain(SENTINEL)
                .contains("request.error requestId=" + requestId)
                .contains("class=java.lang.IllegalStateException")
                .contains("ProblemHandlerTest$ThrowingController.boom:");
        assertThat(frameCount(logs)).isLessThanOrEqualTo(5).isPositive();
    }

    @Test
    void theCatchAllLogsNoMoreThanFiveFramesAndNeverTheMessage() {
        Exception deep = new IllegalStateException("message " + SENTINEL, new RuntimeException("cause " + SENTINEL));

        String frames = ProblemHandler.frames(deep);

        assertThat(frames.split(" ")).hasSize(5);
        assertThat(frames).doesNotContain(SENTINEL).contains("ProblemHandlerTest.");
        Exception noTrace = new RuntimeException("x");
        noTrace.setStackTrace(new StackTraceElement[0]);
        assertThat(ProblemHandler.frames(noTrace)).isEqualTo("-");
    }

    @Test
    void ifRenderingFailsAConstantInternalErrorBodyIsWritten() throws Exception {
        ProblemHandler handler = new ProblemHandler("50MB");
        jakarta.servlet.http.HttpServletRequest broken = Mockito.mock(jakarta.servlet.http.HttpServletRequest.class);
        Mockito.when(broken.getAttribute(Mockito.anyString()))
                .thenThrow(new IllegalStateException("render " + SENTINEL));

        ResponseEntity<?> answer = handler.unexpected(
                new IllegalStateException("x"), broken, new org.springframework.mock.web.MockHttpServletResponse());

        assertThat(answer.getStatusCode().value()).isEqualTo(500);
        assertThat(answer.getBody()).isEqualTo(ProblemHandler.FALLBACK_BODY);
        JsonNode json = new ObjectMapper().readTree(ProblemHandler.FALLBACK_BODY);
        assertThat(json.get("code").asText()).isEqualTo("INTERNAL_ERROR");
        assertThat(json.get("requestId").asText()).isEqualTo(ProblemRenderer.FALLBACK_REQUEST_ID);
        assertThat(ProblemHandler.FALLBACK_BODY).doesNotContain(SENTINEL);
    }

    @Test
    void everyErrorAnswerCarriesTheRequestIdHeaderEqualToTheBodyField() throws Exception {
        for (String path : List.of("/test/llm", "/test/missing", "/test/boom", "/test/does-not-exist")) {
            MvcResult result = mvc.perform(get(path)).andReturn();

            assertThat(result.getResponse().getHeader("X-Request-Id")).as(path).isNotBlank();
            assertThat(ApiCallsJson.field(result, "requestId"))
                    .as(path)
                    .isEqualTo(result.getResponse().getHeader("X-Request-Id"));
        }
    }

    @Test
    void theRequestIdTheFilterSetIsTheOneTheBodyEchoes() throws Exception {
        mvc.perform(get("/test/missing").requestAttr(RequestIdFilter.ATTRIBUTE, "filter-id-1"))
                .andExpect(header().string("X-Request-Id", "filter-id-1"))
                .andExpect(jsonPath("$.requestId").value("filter-id-1"));
    }

    private static long frameCount(String logs) {
        int start = logs.indexOf("frames=");
        String line = logs.substring(start + "frames=".length(), logs.indexOf('\n', start));
        return line.isBlank() ? 0 : line.trim().split(" ").length;
    }

    /** Reads one field of a response body. */
    static final class ApiCallsJson {
        static String field(MvcResult result, String name) throws Exception {
            return new ObjectMapper()
                    .readTree(result.getResponse().getContentAsString())
                    .get(name)
                    .asText();
        }
    }

    @Test
    void everyCodeHasAFixedTitleAndDetail() {
        for (ErrorCode code : ErrorCode.values()) {
            assertThat(code.title()).isNotBlank();
            assertThat(code.detail()).isNotBlank();
            assertThat(code.status()).isBetween(400, 599);
        }
        assertThat(ErrorCode.LLM_BUSY.status()).isEqualTo(429);
        assertThat(ErrorCode.MALFORMED_REQUEST.status()).isEqualTo(400);
        assertThat(ErrorCode.INVALID_QUESTION.status()).isEqualTo(400);
        assertThat(ErrorCode.UNKNOWN_DOCUMENT_IDS.status()).isEqualTo(400);
    }
}
