package dev.docassistant.evaluation.testing;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A stateful fake of the service's document library and question endpoint, on top of {@link FakeServer}. It holds
 * documents, answers duplicates with 409, becomes ready after a number of status polls, and can be told to misbehave.
 */
public final class FakeLibraryService implements AutoCloseable {

    /** One document the fake holds. */
    public static final class Doc {
        public final String id;
        public final String name;
        public String status;
        public String failureReason;
        public int pollsUntilReady;

        Doc(String id, String name, String status, int pollsUntilReady) {
            this.id = id;
            this.name = name;
            this.status = status;
            this.pollsUntilReady = pollsUntilReady;
        }
    }

    /** Answers one question; the default declines. */
    @FunctionalInterface
    public interface QuestionHandler {
        void answer(FakeServer.Exchange exchange, Set<String> scope, String question) throws Exception;
    }

    private static final Pattern FILE_NAME = Pattern.compile("filename=\"([^\"]+)\"");

    private final Map<String, Doc> docs = new LinkedHashMap<>();
    private final AtomicInteger nextId = new AtomicInteger(100);
    private final FakeServer server;

    public volatile boolean rejectKey;
    public volatile boolean stallUploadAnswer;
    public volatile boolean neverReady;
    public volatile int pollsUntilReady = 1;
    public volatile String failIngestionOf;
    public volatile String failDeleteOf;
    public volatile String rejectUploadOf;
    public volatile QuestionHandler questions = (exchange, scope, question) ->
            exchange.json(200, "{\"answered\":false,\"answer\":\"not found\",\"citations\":[]}");
    public final List<String> deleted = new ArrayList<>();

    public FakeLibraryService() {
        this.server = FakeServer.start(this::route);
    }

    public String baseUrl() {
        return server.baseUrl();
    }

    public FakeServer server() {
        return server;
    }

    /** Puts a document in the library before the run: an unrelated one, or a sample that will answer 409. */
    public synchronized Doc preload(String name, String status) {
        Doc doc = new Doc(FakeServer.id(nextId.incrementAndGet()), name, status, 0);
        docs.put(doc.id, doc);
        return doc;
    }

    public synchronized List<Doc> documents() {
        return new ArrayList<>(docs.values());
    }

    public synchronized boolean holds(String id) {
        return docs.containsKey(id);
    }

    public synchronized Doc byName(String name) {
        return docs.values().stream()
                .filter(d -> d.name.equals(name))
                .findFirst()
                .orElse(null);
    }

    private void route(FakeServer.Exchange exchange) throws Exception {
        FakeServer.Seen seen = exchange.request();
        exchange.header("X-Request-Id", "fake-" + nextId.incrementAndGet());
        if (rejectKey) {
            exchange.respond(401, "application/problem+json", "{\"code\":\"UNAUTHORIZED\",\"status\":401}");
            return;
        }
        String method = seen.method();
        String path = seen.path();
        if (path.equals("/api/v1/documents") && method.equals("GET")) {
            exchange.json(200, listJson());
        } else if (path.equals("/api/v1/documents") && method.equals("POST")) {
            upload(exchange, seen);
        } else if (path.startsWith("/api/v1/documents/") && method.equals("GET")) {
            status(exchange, path.substring("/api/v1/documents/".length()));
        } else if (path.startsWith("/api/v1/documents/") && method.equals("DELETE")) {
            delete(exchange, path.substring("/api/v1/documents/".length()));
        } else if (path.equals("/api/v1/questions") && method.equals("POST")) {
            question(exchange, seen);
        } else {
            exchange.respond(404, "application/problem+json", "{\"code\":\"NOT_FOUND\"}");
        }
    }

    private synchronized String listJson() {
        StringBuilder out = new StringBuilder("[");
        for (Doc doc : docs.values()) {
            if (out.length() > 1) {
                out.append(',');
            }
            out.append("{\"id\":\"")
                    .append(doc.id)
                    .append("\",\"fileName\":\"")
                    .append(doc.name)
                    .append("\",\"status\":\"")
                    .append(doc.status)
                    .append("\"}");
        }
        return out.append(']').toString();
    }

    private void upload(FakeServer.Exchange exchange, FakeServer.Seen seen) throws Exception {
        Matcher matcher = FILE_NAME.matcher(seen.bodyText());
        String name = matcher.find() ? matcher.group(1) : "unknown.pdf";
        if (name.equals(rejectUploadOf)) {
            exchange.respond(400, "application/problem+json", "{\"code\":\"EMPTY_UPLOAD\"}");
            return;
        }
        Doc created = null;
        synchronized (this) {
            Doc existing = docs.values().stream()
                    .filter(d -> d.name.equals(name))
                    .findFirst()
                    .orElse(null);
            if (existing != null) {
                exchange.respond(
                        409,
                        "application/problem+json",
                        "{\"code\":\"DUPLICATE_DOCUMENT\",\"existingDocumentId\":\"" + existing.id + "\"}");
                return;
            }
            created = new Doc(FakeServer.id(nextId.incrementAndGet()), name, "pending", pollsUntilReady);
            if (name.equals(failIngestionOf)) {
                created.pollsUntilReady = 1;
                created.failureReason = "UNREADABLE_PDF";
            }
            docs.put(created.id, created);
        }
        if (stallUploadAnswer) {
            exchange.stallBeforeHeaders();
            return;
        }
        exchange.json(202, "{\"id\":\"" + created.id + "\",\"fileName\":\"" + name + "\",\"status\":\"pending\"}");
    }

    private void status(FakeServer.Exchange exchange, String id) throws IOException {
        String body;
        synchronized (this) {
            Doc doc = docs.get(id);
            if (doc == null) {
                body = null;
            } else {
                if (doc.pollsUntilReady > 0) {
                    doc.pollsUntilReady--;
                    if (doc.pollsUntilReady == 0 && !neverReady) {
                        doc.status = doc.failureReason != null ? "failed" : "ready";
                    } else {
                        doc.status = "processing";
                    }
                }
                body = "{\"id\":\"" + doc.id + "\",\"status\":\"" + doc.status + "\""
                        + (doc.failureReason != null && doc.status.equals("failed")
                                ? ",\"failureReason\":\"" + doc.failureReason + "\""
                                : "")
                        + "}";
            }
        }
        if (body == null) {
            exchange.respond(404, "application/problem+json", "{\"code\":\"DOCUMENT_NOT_FOUND\"}");
        } else {
            exchange.json(200, body);
        }
    }

    private void delete(FakeServer.Exchange exchange, String id) throws IOException {
        synchronized (this) {
            if (id.equals(failDeleteOf)) {
                exchange.respond(500, "application/problem+json", "{\"code\":\"INTERNAL_ERROR\"}");
                return;
            }
            if (docs.remove(id) == null) {
                exchange.respond(404, "application/problem+json", "{\"code\":\"DOCUMENT_NOT_FOUND\"}");
                return;
            }
            deleted.add(id);
        }
        exchange.noContent();
    }

    private void question(FakeServer.Exchange exchange, FakeServer.Seen seen) throws Exception {
        tools.jackson.databind.JsonNode json =
                tools.jackson.databind.json.JsonMapper.builder().build().readTree(seen.body());
        Set<String> scope = new java.util.TreeSet<>();
        json.path("documentIds").forEach(node -> scope.add(node.stringValue()));
        questions.answer(exchange, scope, json.path("question").stringValue());
    }

    @Override
    public void close() {
        server.close();
    }
}
