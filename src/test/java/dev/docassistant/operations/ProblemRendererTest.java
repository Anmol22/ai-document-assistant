package dev.docassistant.operations;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ProblemRendererTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> FIELDS =
            Set.of("type", "title", "status", "detail", "code", "requestId", "instance");

    @Test
    void aFilterBodyCarriesTheFullFieldSetAndTheHeaderValueAsRequestId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/documents");
        request.setQueryString("q=SECRET-QUERY");
        request.setAttribute(RequestIdFilter.ATTRIBUTE, "req-123");
        MockHttpServletResponse response = new MockHttpServletResponse();

        ProblemRenderer.write(request, response, ErrorCode.UNAUTHORIZED);

        JsonNode body = JSON.readTree(response.getContentAsString());
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        assertThat(fieldNames(body)).containsExactlyInAnyOrderElementsOf(FIELDS);
        assertThat(body.get("type").asText()).isEqualTo("urn:docassistant:problem:unauthorized");
        assertThat(body.get("title").asText()).isEqualTo(ErrorCode.UNAUTHORIZED.title());
        assertThat(body.get("status").asInt()).isEqualTo(401);
        assertThat(body.get("detail").asText()).isEqualTo(ErrorCode.UNAUTHORIZED.detail());
        assertThat(body.get("code").asText()).isEqualTo("UNAUTHORIZED");
        assertThat(body.get("requestId").asText()).isEqualTo("req-123");
        assertThat(response.getHeader(RequestIdFilter.HEADER)).isEqualTo("req-123");
        assertThat(body.get("instance").asText()).isEqualTo("/api/v1/documents");
        assertThat(response.getContentAsString()).doesNotContain("SECRET-QUERY");
    }

    @Test
    void theAdviceAnswerHasTheSameFieldsAndTheSameRequestIdAsTheHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/documents/abc");
        request.setAttribute(RequestIdFilter.ATTRIBUTE, "from-filter");
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseEntity<ProblemDetail> answer = ProblemRenderer.render(
                ErrorCode.DOCUMENT_NOT_FOUND,
                ErrorCode.DOCUMENT_NOT_FOUND.detail(),
                Map.of("extra", "kept"),
                request,
                response);

        ProblemDetail body = answer.getBody();
        assertThat(answer.getStatusCode().value()).isEqualTo(404);
        assertThat(answer.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(body).isNotNull();
        assertThat(body.getProperties())
                .containsEntry("requestId", "from-filter")
                .containsEntry("code", "DOCUMENT_NOT_FOUND")
                .containsEntry("extra", "kept");
        assertThat(response.getHeader(RequestIdFilter.HEADER)).isEqualTo("from-filter");
        assertThat(body.getInstance()).hasToString("/api/v1/documents/abc");
        assertThat(body.getType()).hasToString("urn:docassistant:problem:document-not-found");
        assertThat(body.getTitle()).isEqualTo(ErrorCode.DOCUMENT_NOT_FOUND.title());
        assertThat(body.getStatus()).isEqualTo(404);
    }

    @Test
    void withoutAFilterAnIdIsGeneratedAndTheHeaderAndBodyAgree() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");
        MockHttpServletResponse response = new MockHttpServletResponse();

        ProblemRenderer.write(request, response, ErrorCode.NOT_FOUND);

        String header = response.getHeader(RequestIdFilter.HEADER);
        assertThat(RequestIdFilter.isValid(header)).isTrue();
        assertThat(JSON.readTree(response.getContentAsString()).get("requestId").asText())
                .isEqualTo(header);
    }

    @Test
    void anAttributeThatIsNotAValidIdIsReplacedNeverEchoed() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");
        request.setAttribute(RequestIdFilter.ATTRIBUTE, "bad id\r\ninjected");
        MockHttpServletResponse response = new MockHttpServletResponse();

        ProblemRenderer.write(request, response, ErrorCode.NOT_FOUND);

        assertThat(response.getContentAsString()).doesNotContain("injected");
        assertThat(RequestIdFilter.isValid(response.getHeader(RequestIdFilter.HEADER)))
                .isTrue();
    }

    @Test
    void jsonEscapesQuotesBackslashesAndControlCharacters() throws Exception {
        String hostile = "a\"b\\c\nd\u0001e f";

        JsonNode body = JSON.readTree(ProblemRenderer.json(ErrorCode.NOT_FOUND, hostile, hostile));

        assertThat(body.get("requestId").asText()).isEqualTo(hostile);
        assertThat(body.get("instance").asText()).isEqualTo(hostile);
        assertThat(ProblemRenderer.json(ErrorCode.NOT_FOUND, "x", null)).doesNotContain("instance");
    }

    @Test
    void aPathThatCannotBeAUriIsEscapedNotLeftOut() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/a b\"c\\d");
        MockHttpServletResponse response = new MockHttpServletResponse();

        ProblemRenderer.write(request, response, ErrorCode.UNAUTHORIZED);

        JsonNode body = JSON.readTree(response.getContentAsString());
        assertThat(body.get("instance").asText())
                .startsWith("/a")
                .doesNotContain(" ")
                .doesNotContain("\"");
    }

    @Test
    void everyCodeRendersItsFixedTextsAndAKebabCaseType() throws Exception {
        for (ErrorCode code : ErrorCode.values()) {
            JsonNode body = JSON.readTree(ProblemRenderer.json(code, "id", "/p"));

            assertThat(body.get("status").asInt()).isEqualTo(code.status());
            assertThat(body.get("title").asText()).isEqualTo(code.title());
            assertThat(body.get("detail").asText()).isEqualTo(code.detail());
            assertThat(body.get("type").asText())
                    .isEqualTo("urn:docassistant:problem:"
                            + code.name().toLowerCase().replace('_', '-'));
        }
    }

    @Test
    void theCatalogueHoldsTheThreeU4CodesAndKeepsTheExistingOnes() {
        assertThat(ErrorCode.UNAUTHORIZED.status()).isEqualTo(401);
        assertThat(ErrorCode.NOT_FOUND.status()).isEqualTo(404);
        assertThat(ErrorCode.METHOD_NOT_ALLOWED.status()).isEqualTo(405);
        List<String> names =
                List.of(ErrorCode.values()).stream().map(Enum::name).toList();
        assertThat(names)
                .contains(
                        "LLM_UNAVAILABLE",
                        "LLM_BUSY",
                        "DOCUMENT_NOT_FOUND",
                        "INVALID_QUESTION",
                        "UNKNOWN_DOCUMENT_IDS",
                        "MALFORMED_REQUEST",
                        "MISSING_FILE",
                        "EMPTY_UPLOAD",
                        "FILE_TOO_LARGE",
                        "UNSUPPORTED_MEDIA_TYPE",
                        "DUPLICATE_DOCUMENT",
                        "INTERNAL_ERROR");
        assertThat(ErrorCode.values()).hasSize(15);
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new LinkedHashSet<>();
        Iterator<String> it = node.fieldNames();
        it.forEachRemaining(names::add);
        return names;
    }
}
