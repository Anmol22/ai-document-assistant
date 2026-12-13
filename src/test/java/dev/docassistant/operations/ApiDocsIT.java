package dev.docassistant.operations;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.docassistant.fixtures.TestPdfs;
import dev.docassistant.support.FakeModelGateway;
import dev.docassistant.support.PostgresIntegrationTest;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * BR16.5, BR16.6, NFR1.14, NFR7.13: the API description and Swagger UI at the real container. Both load without a
 * key, the description lists every {@code /api/v1} operation with the {@code X-API-Key} scheme, the UI does not
 * remember the key, and everything the page links to is served by the service itself.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApiDocsIT extends PostgresIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern REFERENCE = Pattern.compile("(?:src|href)\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern CSS_URL = Pattern.compile("url\\(\\s*[\"']?([^)\"']+)[\"']?\\s*\\)");
    private static final Pattern CSS_IMPORT = Pattern.compile("@import\\s+[\"']([^\"']+)[\"']");
    private static final Pattern QUOTED_URL = Pattern.compile("[\"'](https?://[^\"']+)[\"']");

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    RequestMappingHandlerMapping handlerMapping;

    @Autowired
    FakeModelGateway gateway;

    @Test
    void theDescriptionAndTheUiPageLoadWithoutAKey() throws Exception {
        HttpResponse<String> description = get("/v3/api-docs", null);
        HttpResponse<String> page = get("/swagger-ui.html", null);
        HttpResponse<String> index = get("/swagger-ui/index.html", null);

        assertThat(description.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(description.body()).has("openapi")).isTrue();
        // springdoc redirects the short address to the UI's index page; the redirect is public too.
        assertThat(page.statusCode()).isIn(200, 302);
        assertThat(index.statusCode()).isEqualTo(200);
        assertThat(index.body().toLowerCase(Locale.ROOT)).contains("swagger");
    }

    @Test
    void everyApiV1OperationIsInTheDescriptionWithTheKeyScheme() throws Exception {
        JsonNode description = JSON.readTree(get("/v3/api-docs", null).body());
        JsonNode paths = description.get("paths");
        List<String> expected = new ArrayList<>();

        for (var entry : handlerMapping.getHandlerMethods().entrySet()) {
            RequestMappingInfo info = entry.getKey();
            HandlerMethod method = entry.getValue();
            if (!method.getBeanType().getPackageName().startsWith("dev.docassistant")
                    || info.getPathPatternsCondition() == null) {
                continue;
            }
            for (String pattern : info.getPathPatternsCondition().getPatternValues()) {
                if (!pattern.startsWith("/api/v1/")) {
                    continue;
                }
                for (RequestMethod verb : info.getMethodsCondition().getMethods()) {
                    String operation = verb.name().toLowerCase(Locale.ROOT);
                    expected.add(verb + " " + pattern);
                    JsonNode node = paths.path(pattern).path(operation);
                    assertThat(node.isMissingNode()).as(verb + " " + pattern).isFalse();
                    assertThat(node.path("security").toString())
                            .as("security of " + verb + " " + pattern)
                            .isEqualTo("[{\"ApiKey\":[]}]");
                }
            }
        }

        assertThat(expected)
                .contains(
                        "POST /api/v1/documents",
                        "GET /api/v1/documents",
                        "GET /api/v1/documents/{id}",
                        "DELETE /api/v1/documents/{id}",
                        "POST /api/v1/questions");
    }

    @Test
    void theOnlySecuritySchemeIsTheApiKeyHeaderAndHealthNeedsNone() throws Exception {
        JsonNode description = JSON.readTree(get("/v3/api-docs", null).body());

        JsonNode schemes = description.at("/components/securitySchemes");
        assertThat(schemes.size()).isEqualTo(1);
        assertThat(schemes.get("ApiKey").get("type").asText()).isEqualTo("apiKey");
        assertThat(schemes.get("ApiKey").get("in").asText()).isEqualTo("header");
        assertThat(schemes.get("ApiKey").get("name").asText()).isEqualTo("X-API-Key");
        assertThat(description.at("/paths/~1actuator~1health/get/security").toString())
                .isEqualTo("[]");
        // A relative servers entry, so the description names no host.
        assertThat(description.get("servers").toString()).isEqualTo("[{\"url\":\"/\"}]");
        assertThat(description.toString()).doesNotContain("localhost").doesNotContain("127.0.0.1");
    }

    @Test
    void swaggerUiDoesNotRememberTheKey() throws Exception {
        HttpResponse<String> config = get("/v3/api-docs/swagger-config", null);

        assertThat(config.statusCode()).isEqualTo(200);
        JsonNode json = JSON.readTree(config.body());
        assertThat(json.has("persistAuthorization")).isTrue();
        assertThat(json.get("persistAuthorization").asBoolean()).isFalse();
    }

    @Test
    void theUiPageAndEveryFileItLinksToAreServedByTheServiceItself() throws Exception {
        String own = "http://127.0.0.1:" + port;
        Set<String> visited = new LinkedHashSet<>();
        List<String> queue = new ArrayList<>(List.of("/swagger-ui/index.html"));
        List<String> foreign = new ArrayList<>();

        while (!queue.isEmpty() && visited.size() < 40) {
            String path = queue.remove(0);
            if (!visited.add(path)) {
                continue;
            }
            HttpResponse<String> response = get(path, null);
            assertThat(response.statusCode()).as(path).isEqualTo(200);
            if (path.endsWith(".js") && !path.contains("initializer")) {
                // The UI bundle holds links to documentation sites as plain strings; it is only fetched.
                continue;
            }
            List<String> references = new ArrayList<>();
            collect(REFERENCE, response.body(), references);
            if (path.endsWith(".css")) {
                collect(CSS_URL, response.body(), references);
                collect(CSS_IMPORT, response.body(), references);
            }
            if (path.contains("initializer")) {
                collect(QUOTED_URL, response.body(), references);
            }
            for (String reference : references) {
                if (reference.startsWith("data:") || reference.startsWith("#")) {
                    continue;
                }
                URI resolved = URI.create(own + path).resolve(reference.trim());
                if (resolved.getHost() != null
                        && !(resolved.getHost().equals("127.0.0.1") && resolved.getPort() == port)) {
                    foreign.add(path + " -> " + reference);
                } else if (resolved.getPath() != null && resolved.getPath().startsWith("/swagger-ui")) {
                    queue.add(resolved.getPath());
                }
            }
        }

        assertThat(foreign).isEmpty();
        assertThat(visited).hasSizeGreaterThanOrEqualTo(3);
        assertThat(visited).anyMatch(file -> file.endsWith(".js")).anyMatch(file -> file.endsWith(".css"));
    }

    @Test
    void theDescriptionHoldsNoUploadedOrAskedTextAndNoKey() throws Exception {
        String marker = "Zebramarkerdescription";
        gateway.reset();
        // Content that has passed through the service must not show up in the generated description.
        String boundary = "----docs" + System.nanoTime();
        byte[] pdf = TestPdfs.pdf(List.of("Text " + marker));
        byte[] head = ("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + marker
                        + ".pdf\"\r\nContent-Type: application/pdf\r\n\r\n")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
        body.write(head);
        body.write(pdf);
        body.write(tail);
        HttpResponse<String> uploaded = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/documents"))
                        .header("X-API-Key", API_KEY)
                        .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                        .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(uploaded.statusCode()).isEqualTo(202);
        http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/questions"))
                        .header("X-API-Key", API_KEY)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"question\":\"What about " + marker + "?\"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());

        String description = get("/v3/api-docs", null).body();
        String config = get("/v3/api-docs/swagger-config", null).body();

        assertThat(description).doesNotContain(marker).doesNotContain(API_KEY);
        assertThat(config).doesNotContain(marker).doesNotContain(API_KEY);
    }

    private static void collect(Pattern pattern, String text, List<String> into) {
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            into.add(matcher.group(1));
        }
    }

    private HttpResponse<String> get(String path, String key) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(20))
                .GET();
        if (key != null) {
            request.header("X-API-Key", key);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
