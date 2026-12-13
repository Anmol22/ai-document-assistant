package dev.docassistant.evaluation.client;

import static dev.docassistant.evaluation.testing.FakeServer.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.docassistant.evaluation.client.ServiceClient.AskResult;
import dev.docassistant.evaluation.client.ServiceClient.DocumentState;
import dev.docassistant.evaluation.client.ServiceClient.UploadResult;
import dev.docassistant.evaluation.scoring.Citation;
import dev.docassistant.evaluation.testing.FakeServer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ServiceClientTest {

    private static final String KEY = "sentinel-key-9f3a7c1d";
    private static final Duration LIMIT = Duration.ofMillis(500);
    private static final QuestionScope SCOPE = new QuestionScope(Set.of(id(2), id(1)));

    private static ServiceClient client(FakeServer server) {
        return new ServiceClient(server.baseUrl(), new ApiKey(KEY), Duration.ofSeconds(2), LIMIT, LIMIT);
    }

    @Test
    void allFiveOperationsSucceedAndSendTheKeyAndRequestId() throws Exception {
        try (FakeServer server = FakeServer.start(exchange -> {
                    String method = exchange.request().method();
                    String path = exchange.request().path();
                    exchange.header("X-Request-Id", "server-echo-1");
                    if (method.equals("GET") && path.equals("/api/v1/documents")) {
                        exchange.json(200, "[]");
                    } else if (method.equals("POST") && path.equals("/api/v1/documents")) {
                        exchange.json(202, "{\"id\":\"" + id(1) + "\",\"fileName\":\"a.pdf\",\"status\":\"pending\"}");
                    } else if (method.equals("GET") && path.equals("/api/v1/documents/" + id(1))) {
                        exchange.json(200, "{\"id\":\"" + id(1) + "\",\"status\":\"ready\",\"pageCount\":5}");
                    } else if (method.equals("DELETE") && path.equals("/api/v1/documents/" + id(1))) {
                        exchange.noContent();
                    } else if (method.equals("POST") && path.equals("/api/v1/questions")) {
                        exchange.json(
                                200,
                                "{\"answered\":true,\"answer\":\"x\",\"citations\":[{\"documentId\":\"" + id(1)
                                        + "\",\"fileName\":\"a.pdf\",\"page\":3,\"excerpt\":\"e\"}]}");
                    } else {
                        exchange.json(404, "{\"code\":\"DOCUMENT_NOT_FOUND\"}");
                    }
                });
                ServiceClient client = client(server)) {

            CallInfo list = client.listDocuments("eval-ab12cd34-list");
            UploadResult upload = client.upload("a.pdf", new byte[] {1, 2, 3}, "eval-ab12cd34-up1");
            DocumentState state = client.getDocument(id(1), "eval-ab12cd34-st1");
            CallInfo delete = client.deleteDocument(id(1), "eval-ab12cd34-del1");
            AskResult ask = client.ask(SCOPE, "a question?", "eval-ab12cd34-E01");

            assertThat(list.ok()).isTrue();
            assertThat(list.requestId()).isEqualTo("server-echo-1");
            assertThat(upload.info().ok()).isTrue();
            assertThat(upload.documentId()).isEqualTo(id(1));
            assertThat(state.status()).isEqualTo("ready");
            assertThat(delete.ok()).isTrue();
            assertThat(delete.httpStatus()).isEqualTo(204);
            assertThat(ask.info().ok()).isTrue();
            assertThat(ask.answer().answered()).isTrue();
            assertThat(ask.answer().citations()).containsExactly(new Citation(id(1), 3));

            assertThat(server.requests()).hasSize(5);
            assertThat(server.requests())
                    .allSatisfy(seen -> assertThat(seen.header("X-API-Key")).isEqualTo(KEY));
            assertThat(server.requests())
                    .extracting(seen -> seen.header("X-Request-Id"))
                    .containsExactly(
                            "eval-ab12cd34-list",
                            "eval-ab12cd34-up1",
                            "eval-ab12cd34-st1",
                            "eval-ab12cd34-del1",
                            "eval-ab12cd34-E01");
        }
    }

    @Test
    void theQuestionBodyCarriesTheScopeAndNothingElse() throws Exception {
        try (FakeServer server = FakeServer.start(exchange -> exchange.json(200, "{\"answered\":false}"));
                ServiceClient client = client(server)) {

            AskResult result = client.ask(SCOPE, "Is it \"quoted\"?", "eval-ab12cd34-E02");

            assertThat(result.answer().answered()).isFalse();
            assertThat(result.answer().citations()).isEmpty();
            assertThat(server.requests().get(0).bodyText())
                    .isEqualTo("{\"question\":\"Is it \\\"quoted\\\"?\",\"documentIds\":[\"" + id(1) + "\",\"" + id(2)
                            + "\"]}");
            assertThat(server.requests().get(0).header("Content-Type")).isEqualTo("application/json");
        }
    }

    @Test
    void uploadSendsAMultipartFileAndAn409GivesTheExistingId() throws Exception {
        try (FakeServer server = FakeServer.start(exchange -> exchange.json(
                        409, "{\"code\":\"DUPLICATE_DOCUMENT\",\"existingDocumentId\":\"" + id(7) + "\"}"));
                ServiceClient client = client(server)) {

            UploadResult result =
                    client.upload("sample-one.pdf", "PDF-BYTES".getBytes(StandardCharsets.US_ASCII), "r1");

            assertThat(result.info().ok()).isFalse();
            assertThat(result.info().httpStatus()).isEqualTo(409);
            assertThat(result.info().errorCode()).isEqualTo("DUPLICATE_DOCUMENT");
            assertThat(result.documentId()).isNull();
            assertThat(result.existingDocumentId()).isEqualTo(id(7));
            assertThat(server.requests().get(0).header("Content-Type")).startsWith("multipart/form-data; boundary=");
            assertThat(server.requests().get(0).bodyText())
                    .contains("name=\"file\"; filename=\"sample-one.pdf\"")
                    .contains("Content-Type: application/pdf")
                    .contains("PDF-BYTES");
        }
    }

    @Test
    void aRedirectIsAnErrorAndTheOtherHostIsNeverCalled() throws Exception {
        try (FakeServer other = FakeServer.start(exchange -> exchange.json(200, "[]"));
                FakeServer server =
                        FakeServer.start(exchange -> exchange.redirect(other.baseUrl() + "/api/v1/documents"));
                ServiceClient client = client(server)) {

            CallInfo info = client.listDocuments("r1");

            assertThat(info.ok()).isFalse();
            assertThat(info.kind()).isEqualTo(CallKind.HTTP_ERROR);
            assertThat(info.httpStatus()).isEqualTo(302);
            assertThat(info.errorCode()).isEqualTo("REDIRECT_REFUSED");
            assertThat(other.requests()).isEmpty();
        }
    }

    @Test
    void aStallBeforeTheHeadersEndsAtTheLimit() throws Exception {
        try (FakeServer server = FakeServer.start(FakeServer.Exchange::stallBeforeHeaders);
                ServiceClient client = client(server)) {

            long started = System.nanoTime();
            AskResult result = client.ask(SCOPE, "q", "r1");
            long elapsedMs = (System.nanoTime() - started) / 1_000_000;

            assertThat(result.info().kind()).isEqualTo(CallKind.CLIENT_TIMEOUT);
            assertThat(result.info().errorCode()).isEqualTo("CLIENT_TIMEOUT");
            assertThat(result.answer()).isNull();
            assertThat(elapsedMs).isBetween(LIMIT.toMillis() - 50, LIMIT.toMillis() + 1500);
        }
    }

    @Test
    void aStallInTheMiddleOfTheBodyEndsAtTheLimitNotLater() throws Exception {
        try (FakeServer server = FakeServer.start(FakeServer.Exchange::stallInTheMiddleOfTheBody);
                ServiceClient client = client(server)) {

            long started = System.nanoTime();
            AskResult result = client.ask(SCOPE, "q", "r1");
            long elapsedMs = (System.nanoTime() - started) / 1_000_000;

            assertThat(result.info().kind()).isEqualTo(CallKind.CLIENT_TIMEOUT);
            assertThat(elapsedMs).isBetween(LIMIT.toMillis() - 50, LIMIT.toMillis() + 1500);
        }
    }

    @Test
    void everyShortCallHasItsOwnDeadline() throws Exception {
        try (FakeServer server = FakeServer.start(FakeServer.Exchange::stallBeforeHeaders);
                ServiceClient client = client(server)) {

            assertThat(client.listDocuments("r1").kind()).isEqualTo(CallKind.CLIENT_TIMEOUT);
            assertThat(client.upload("a.pdf", new byte[1], "r2").info().kind()).isEqualTo(CallKind.CLIENT_TIMEOUT);
            assertThat(client.getDocument(id(1), "r3").info().kind()).isEqualTo(CallKind.CLIENT_TIMEOUT);
            assertThat(client.deleteDocument(id(1), "r4").kind()).isEqualTo(CallKind.CLIENT_TIMEOUT);
        }
    }

    @Test
    void aBodyOverOneMebibyteIsUnreadable() throws Exception {
        try (FakeServer server = FakeServer.start(exchange -> exchange.hugeBody(2 * 1024 * 1024));
                ServiceClient client = new ServiceClient(
                        server.baseUrl(), new ApiKey(KEY), Duration.ofSeconds(2), Duration.ofSeconds(10), LIMIT)) {

            AskResult result = client.ask(SCOPE, "q", "r1");

            assertThat(result.info().kind()).isEqualTo(CallKind.UNREADABLE_RESPONSE);
            assertThat(result.info().httpStatus()).isEqualTo(200);
            assertThat(result.answer()).isNull();
        }
    }

    @Test
    void aTruncatedBodyIsUnreadable() throws Exception {
        try (FakeServer server = FakeServer.start(FakeServer.Exchange::truncatedBody);
                ServiceClient client = new ServiceClient(
                        server.baseUrl(),
                        new ApiKey(KEY),
                        Duration.ofSeconds(2),
                        Duration.ofSeconds(10),
                        Duration.ofSeconds(10))) {

            AskResult result = client.ask(SCOPE, "q", "r1");

            assertThat(result.info().kind()).isEqualTo(CallKind.UNREADABLE_RESPONSE);
        }
    }

    @Test
    void aBodyThatIsNotTheExpectedShapeIsUnreadable() throws Exception {
        String[] bodies = {
            "not json at all",
            "{\"answer\":\"no flag\"}",
            "{\"answered\":\"yes\"}",
            "{\"answered\":true,\"citations\":[{\"documentId\":\"" + id(1) + "\"}]}",
            "{\"answered\":true,\"citations\":[{\"documentId\":\"not-a-uuid\",\"page\":1}]}",
            "{\"answered\":true,\"citations\":\"none\"}",
            ""
        };
        for (String body : bodies) {
            try (FakeServer server = FakeServer.start(exchange -> exchange.json(200, body));
                    ServiceClient client = client(server)) {

                AskResult result = client.ask(SCOPE, "q", "r1");

                assertThat(result.info().kind()).as(body).isEqualTo(CallKind.UNREADABLE_RESPONSE);
                assertThat(result.answer()).isNull();
            }
        }
    }

    @Test
    void unknownResponseFieldsAreIgnored() throws Exception {
        try (FakeServer server = FakeServer.start(exchange -> exchange.json(
                        200,
                        "{\"answered\":true,\"extra\":{\"deep\":[1,2]},\"citations\":[{\"documentId\":\""
                                + "ABCDEF01-0000-4000-8000-00000000000A"
                                + "\",\"page\":2,\"newField\":true,\"excerpt\":\"x\"}]}"));
                ServiceClient client = client(server)) {

            AskResult result = client.ask(SCOPE, "q", "r1");

            assertThat(result.info().ok()).isTrue();
            // Ids are compared lower-cased, however the service spells them.
            assertThat(result.answer().citations())
                    .containsExactly(new Citation("abcdef01-0000-4000-8000-00000000000a", 2));
        }
    }

    @Test
    void aProblemAnswerGivesItsCodeAndNeverItsText() throws Exception {
        try (FakeServer server = FakeServer.start(exchange -> {
                    exchange.header("X-Request-Id", "req-77");
                    exchange.respond(
                            503,
                            "application/problem+json",
                            "{\"code\":\"LLM_UNAVAILABLE\",\"title\":\"TITLE-TEXT\",\"detail\":\"DETAIL-TEXT " + KEY
                                    + "\"}");
                });
                ServiceClient client = client(server)) {

            AskResult result = client.ask(SCOPE, "q", "r1");

            assertThat(result.info().kind()).isEqualTo(CallKind.HTTP_ERROR);
            assertThat(result.info().httpStatus()).isEqualTo(503);
            assertThat(result.info().errorCode()).isEqualTo("LLM_UNAVAILABLE");
            assertThat(result.info().requestId()).isEqualTo("req-77");
            assertThat(result.toString())
                    .doesNotContain("TITLE-TEXT")
                    .doesNotContain("DETAIL-TEXT")
                    .doesNotContain(KEY);
        }
    }

    @Test
    void anErrorWithoutAUsableCodeFallsBackToAFixedForm() throws Exception {
        try (FakeServer server =
                        FakeServer.start(exchange -> exchange.json(500, "{\"code\":\"lower case <script>\"}"));
                ServiceClient client = client(server)) {
            assertThat(client.listDocuments("r1").errorCode()).isEqualTo("UNKNOWN_CODE");
        }
        try (FakeServer server = FakeServer.start(exchange -> exchange.respond(502, "text/html", "<html>bad</html>"));
                ServiceClient client = client(server)) {
            assertThat(client.listDocuments("r1").errorCode()).isEqualTo("HTTP_502");
        }
    }

    @Test
    void aMalformedResponseRequestIdIsDropped() throws Exception {
        try (FakeServer server = FakeServer.start(exchange -> {
                    exchange.header("X-Request-Id", "has spaces and $ymbols");
                    exchange.json(200, "[]");
                });
                ServiceClient client = client(server)) {
            assertThat(client.listDocuments("r1").requestId()).isNull();
        }
    }

    @Test
    void aStatusAnswerGivesTheFailureReasonCode() throws Exception {
        try (FakeServer server = FakeServer.start(exchange ->
                        exchange.json(200, "{\"status\":\"failed\",\"failureReason\":\"UNREADABLE_PDF\"}"));
                ServiceClient client = client(server)) {

            DocumentState state = client.getDocument(id(1), "r1");

            assertThat(state.status()).isEqualTo("failed");
            assertThat(state.failureReason()).isEqualTo("UNREADABLE_PDF");
        }
    }

    @Test
    void aRefusedConnectionIsUnreachable() throws Exception {
        FakeServer server = FakeServer.start(exchange -> exchange.json(200, "[]"));
        String address = server.baseUrl();
        server.close();
        try (ServiceClient client = new ServiceClient(address, new ApiKey(KEY), Duration.ofSeconds(2), LIMIT, LIMIT)) {

            CallInfo info = client.listDocuments("r1");

            assertThat(info.kind()).isEqualTo(CallKind.UNREACHABLE);
            assertThat(info.errorCode()).isEqualTo("UNREACHABLE");
        }
    }

    @Test
    void theKeyNeverAppearsInTextForms() throws Exception {
        ApiKey key = new ApiKey(KEY);
        try (FakeServer server = FakeServer.start(exchange -> exchange.json(401, "{\"code\":\"UNAUTHORIZED\"}"));
                ServiceClient client = new ServiceClient(server.baseUrl(), key, Duration.ofSeconds(2), LIMIT, LIMIT)) {

            CallInfo info = client.listDocuments("r1");

            assertThat(info.errorCode()).isEqualTo("UNAUTHORIZED");
            assertThat(key.toString()).doesNotContain(KEY).contains("****");
            assertThat(client.toString()).doesNotContain(KEY);
            assertThat(info.toString()).doesNotContain(KEY);
        }
    }

    @Test
    void aRequestIdOutsideTheAllowedFormIsRejectedBeforeAnyCall() throws Exception {
        try (FakeServer server = FakeServer.start(exchange -> exchange.json(200, "[]"));
                ServiceClient client = client(server)) {

            assertThatThrownBy(() -> client.listDocuments("bad id")).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> client.listDocuments("x".repeat(65))).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> client.listDocuments("")).isInstanceOf(IllegalArgumentException.class);
            assertThat(server.requests()).isEmpty();
        }
    }

    @Test
    void aDocumentIdThatIsNotAnIdIsRejectedBeforeAnyCall() throws Exception {
        try (FakeServer server = FakeServer.start(exchange -> exchange.json(200, "{}"));
                ServiceClient client = client(server)) {

            assertThatThrownBy(() -> client.getDocument("../etc/passwd", "r1"))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> client.deleteDocument("x", "r1")).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> client.upload("../a.pdf", new byte[1], "r1"))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(server.requests()).isEmpty();
        }
    }

    @Test
    void aMalformedBaseAddressIsRejectedWithoutShowingIt() {
        for (String bad :
                new String[] {"ftp://host", "not a url", "http://user:pw@host:80", "//host", "", null, "http://"}) {
            assertThatThrownBy(() -> ServiceClient.normaliseBase(bad))
                    .as(String.valueOf(bad))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("BASE_URL is not a valid http or https address");
        }
        assertThat(ServiceClient.normaliseBase("http://127.0.0.1:8080/")).isEqualTo("http://127.0.0.1:8080");
        assertThat(ServiceClient.normaliseBase("https://docs.example.org:9443"))
                .isEqualTo("https://docs.example.org:9443");
    }

    @Test
    void aQuestionScopeNeedsAtLeastOneDocument() {
        assertThatThrownBy(() -> new QuestionScope(Set.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ApiKey(" ")).isInstanceOf(IllegalArgumentException.class);
    }
}
