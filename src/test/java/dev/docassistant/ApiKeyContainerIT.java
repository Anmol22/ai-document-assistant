package dev.docassistant;

import static org.assertj.core.api.Assertions.assertThat;

import dev.docassistant.support.PostgresIntegrationTest;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Review R-01 at the real container: the whole application on embedded Tomcat (random port) with the
 * fake gateway. Path parameters, doubled slashes and case changes must never get past the API key,
 * while the same semicolon path with the key still reaches the controller (so the 401s are not just
 * Tomcat refusing the path).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApiKeyContainerIT extends PostgresIntegrationTest {

    private static final String UNKNOWN_ID = "00000000-0000-0000-0000-000000000000";

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    @Value("${local.server.port}")
    int port;

    @Test
    void pathParameterSpellingWithoutTheKeyIsUnauthorized() throws Exception {
        assertThat(get("/api;x=1/v1/documents/" + UNKNOWN_ID, null)).isEqualTo(401);
    }

    @Test
    void otherUnusualSpellingsWithoutTheKeyAreUnauthorized() throws Exception {
        assertThat(get("/api/v1/documents/" + UNKNOWN_ID, null)).isEqualTo(401);
        assertThat(get("//api/v1/documents/" + UNKNOWN_ID, null)).isEqualTo(401);
        assertThat(get("/api/v1;x=1/documents/" + UNKNOWN_ID, null)).isEqualTo(401);
        assertThat(get("/API/v1/documents/" + UNKNOWN_ID, null)).isEqualTo(401);
        assertThat(get("/api/v1/documents/" + UNKNOWN_ID, "wrong-key")).isEqualTo(401);
    }

    @Test
    void theSemicolonPathIsRoutedToTheControllerOnceTheKeyIsPresent() throws Exception {
        // The 404 for an unknown id comes from the document controller: the path is live, so the
        // 401 above is the key check and not the container rejecting the request.
        assertThat(get("/api;x=1/v1/documents/" + UNKNOWN_ID, API_KEY)).isEqualTo(404);
        assertThat(get("/api/v1/documents/" + UNKNOWN_ID, API_KEY)).isEqualTo(404);
    }

    @Test
    void theUnauthorizedAnswerIsTheStandardProblemBodyWithTheRequestIdOfTheHeader() throws Exception {
        HttpResponse<String> response = send("/api/v1/documents/" + UNKNOWN_ID, null, "caller-id-401");

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("Content-Type"))
                .hasValueSatisfying(type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(response.headers().firstValue("WWW-Authenticate")).isEmpty();
        assertThat(response.headers().firstValue("X-Request-Id")).contains("caller-id-401");
        assertThat(response.body())
                .contains("\"code\":\"UNAUTHORIZED\"")
                .contains("\"requestId\":\"caller-id-401\"")
                .contains("\"status\":401");
    }

    @Test
    void aWrongAndAMissingKeyGetTheSameAnswerBytesApartFromTheRequestId() throws Exception {
        HttpResponse<String> missing = send("/api/v1/documents", null, "same-id");
        HttpResponse<String> wrong = send("/api/v1/documents", "wrong-key", "same-id");

        assertThat(wrong.statusCode()).isEqualTo(missing.statusCode()).isEqualTo(401);
        assertThat(wrong.body()).isEqualTo(missing.body());
    }

    private HttpResponse<String> send(String path, String key, String requestId)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .header("X-Request-Id", requestId)
                .GET();
        if (key != null) {
            request.header("X-API-Key", key);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private int get(String path, String key) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .GET();
        if (key != null) {
            request.header("X-API-Key", key);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.discarding())
                .statusCode();
    }
}
