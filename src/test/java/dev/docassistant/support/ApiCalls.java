package dev.docassistant.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Small helpers for driving the public API through MockMvc in integration tests. */
public final class ApiCalls {

    private static final ObjectMapper JSON = new ObjectMapper();

    private ApiCalls() {}

    public static JsonNode upload(MockMvc mvc, String fileName, byte[] bytes) throws Exception {
        MvcResult result = uploadRaw(mvc, fileName, "application/pdf", bytes);
        if (result.getResponse().getStatus() != 202) {
            throw new AssertionError("upload returned " + result.getResponse().getStatus());
        }
        return JSON.readTree(result.getResponse().getContentAsString());
    }

    /** Posts one {@code file} part with the given declared type and returns the result, whatever its status. */
    public static MvcResult uploadRaw(MockMvc mvc, String fileName, String contentType, byte[] bytes) throws Exception {
        return mvc.perform(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("file", fileName, contentType, bytes))
                        .header("X-API-Key", PostgresIntegrationTest.API_KEY))
                .andReturn();
    }

    /** {@code DELETE /api/v1/documents/{id}}; returns the HTTP status. */
    public static int delete(MockMvc mvc, String id) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                                "/api/v1/documents/{id}", id)
                        .header("X-API-Key", PostgresIntegrationTest.API_KEY))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    /** {@code GET /api/v1/documents}. */
    public static JsonNode list(MockMvc mvc) throws Exception {
        String body = mvc.perform(get("/api/v1/documents").header("X-API-Key", PostgresIntegrationTest.API_KEY))
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JSON.readTree(body);
    }

    /** Polls the status endpoint until the document leaves pending/processing, or fails after the timeout. */
    public static JsonNode awaitFinalStatus(MockMvc mvc, String id, Duration timeout) throws Exception {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            JsonNode document = status(mvc, id);
            String status = document.get("status").asText();
            if (status.equals("ready") || status.equals("failed")) {
                return document;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("document " + id + " did not finish within " + timeout);
    }

    /** Polls until the queue has nothing queued or running, so a test can assert what a run left behind. */
    public static void awaitIdle(dev.docassistant.ingestion.IngestionQueue queue, Duration timeout)
            throws InterruptedException {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            dev.docassistant.ingestion.IngestionStatus status = queue.status();
            if (status.queued() == 0 && status.active() == 0) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("ingestion did not go idle within " + timeout);
    }

    public static JsonNode status(MockMvc mvc, String id) throws Exception {
        String body = mvc.perform(
                        get("/api/v1/documents/{id}", id).header("X-API-Key", PostgresIntegrationTest.API_KEY))
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JSON.readTree(body);
    }

    public static MvcResult ask(MockMvc mvc, String question) throws Exception {
        return mvc.perform(post("/api/v1/questions")
                        .header("X-API-Key", PostgresIntegrationTest.API_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(java.util.Map.of("question", question))))
                .andReturn();
    }

    /** A question limited to the given documents ({@code documentIds}). */
    public static MvcResult ask(MockMvc mvc, String question, java.util.List<?> documentIds) throws Exception {
        return askRaw(mvc, JSON.writeValueAsString(java.util.Map.of("question", question, "documentIds", documentIds)));
    }

    /** Posts the body exactly as given, for malformed and oversized requests. */
    public static MvcResult askRaw(MockMvc mvc, String body) throws Exception {
        return mvc.perform(post("/api/v1/questions")
                        .header("X-API-Key", PostgresIntegrationTest.API_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
    }

    public static JsonNode json(MvcResult result) throws Exception {
        return JSON.readTree(result.getResponse().getContentAsString());
    }
}
