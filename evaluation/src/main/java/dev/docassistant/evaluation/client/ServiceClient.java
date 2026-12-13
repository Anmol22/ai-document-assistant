package dev.docassistant.evaluation.client;

import dev.docassistant.evaluation.scoring.AnswerView;
import dev.docassistant.evaluation.scoring.Citation;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The only class that opens a connection. An ordinary client of the public REST API with exactly five operations
 * (BR25.2). Redirects are never followed (NFR7.18). Every call is one task with one deadline that covers sending and the
 * whole bounded body read, so a stalled body cannot outlast the limit (NFR12.19, NFR12.20). Results hold only what the
 * run needs: statuses, ids, the {@code answered} flag, citation ids and pages, and stable codes. Never free text.
 */
public final class ServiceClient implements AutoCloseable {

    /** The longest response body that is read (NFR12.20). */
    public static final int MAX_BODY_BYTES = 1024 * 1024;

    public static final Duration CONNECT_LIMIT = Duration.ofSeconds(5);
    public static final Duration SHORT_CALL_LIMIT = Duration.ofSeconds(30);

    private static final Pattern REQUEST_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final Pattern ERROR_CODE = Pattern.compile("[A-Z0-9_]{1,64}");
    private static final Pattern UUID_TEXT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern FILE_NAME = Pattern.compile("[A-Za-z0-9._-]{1,100}");
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private final String base;
    private final ApiKey key;
    private final Duration shortLimit;
    private final Duration questionLimit;
    private final HttpClient http;
    private final ExecutorService executor;

    /** The production client: 5 s to connect, 30 s for every call except a question, which gets the given limit. */
    public static ServiceClient create(String baseUrl, ApiKey key, Duration questionLimit) {
        return new ServiceClient(baseUrl, key, CONNECT_LIMIT, SHORT_CALL_LIMIT, questionLimit);
    }

    public ServiceClient(
            String baseUrl, ApiKey key, Duration connectLimit, Duration shortLimit, Duration questionLimit) {
        this.base = normaliseBase(baseUrl);
        this.key = key;
        this.shortLimit = shortLimit;
        this.questionLimit = questionLimit;
        this.http = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectLimit)
                .build();
        this.executor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "evaluation-http");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** Checks that the address is a plain {@code http} or {@code https} address with a host (NFR11.2). */
    public static String normaliseBase(String baseUrl) {
        URI uri;
        try {
            uri = URI.create(baseUrl == null ? "" : baseUrl.strip());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("BASE_URL is not a valid http or https address");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if ((!scheme.equals("http") && !scheme.equals("https"))
                || uri.getHost() == null
                || uri.getUserInfo() != null
                || uri.getQuery() != null
                || uri.getFragment() != null) {
            throw new IllegalArgumentException("BASE_URL is not a valid http or https address");
        }
        String text = uri.toString();
        return text.endsWith("/") ? text.substring(0, text.length() - 1) : text;
    }

    @Override
    public void close() {
        executor.shutdownNow();
        http.shutdownNow();
    }

    @Override
    public String toString() {
        return "ServiceClient[" + base + "]";
    }

    // ---- The five C1 operations -------------------------------------------------------------------------------

    /** Lists the documents. The list itself is dropped: only whether the service answered and accepted the key. */
    public CallInfo listDocuments(String requestId) {
        Reply reply = exchange(request("/api/v1/documents").GET(), shortLimit, requestId);
        CallInfo failure = failureOf(reply);
        if (failure != null) {
            return failure;
        }
        JsonNode json = parse(reply);
        return json != null && json.isArray() ? CallInfo.success(reply.status, reply.requestId) : unreadable(reply);
    }

    /** Uploads one PDF. A 202 gives {@code documentId}; a 409 DUPLICATE_DOCUMENT gives {@code existingDocumentId}. */
    public UploadResult upload(String fileName, byte[] pdf, String requestId) {
        if (!FILE_NAME.matcher(fileName).matches()) {
            throw new IllegalArgumentException("the sample file name is not a plain file name");
        }
        String boundary = "evaluation-" + UUID.randomUUID();
        byte[] body = multipart(boundary, fileName, pdf);
        HttpRequest.Builder builder = request("/api/v1/documents")
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body));
        Reply reply = exchange(builder, shortLimit, requestId);
        if (reply.failure == null && reply.status == 409) {
            JsonNode json = parse(reply);
            String existing = json == null ? null : uuidField(json, "existingDocumentId");
            return new UploadResult(failureOf(reply), null, existing);
        }
        CallInfo failure = failureOf(reply);
        if (failure != null) {
            return new UploadResult(failure, null, null);
        }
        JsonNode json = parse(reply);
        String id = json == null ? null : uuidField(json, "id");
        if (id == null) {
            return new UploadResult(unreadable(reply), null, null);
        }
        return new UploadResult(CallInfo.success(reply.status, reply.requestId), id, null);
    }

    /** Reads one document's status. */
    public DocumentState getDocument(String documentId, String requestId) {
        Reply reply =
                exchange(request("/api/v1/documents/" + checkedId(documentId)).GET(), shortLimit, requestId);
        CallInfo failure = failureOf(reply);
        if (failure != null) {
            return new DocumentState(failure, null, null);
        }
        JsonNode json = parse(reply);
        if (json == null || !json.path("status").isString()) {
            return new DocumentState(unreadable(reply), null, null);
        }
        JsonNode reason = json.path("failureReason");
        return new DocumentState(
                CallInfo.success(reply.status, reply.requestId),
                json.path("status").stringValue(),
                reason.isString() && ERROR_CODE.matcher(reason.stringValue()).matches() ? reason.stringValue() : null);
    }

    /** Deletes one document. A 404 is reported as an HTTP error with status 404; the library treats it as gone. */
    public CallInfo deleteDocument(String documentId, String requestId) {
        Reply reply =
                exchange(request("/api/v1/documents/" + checkedId(documentId)).DELETE(), shortLimit, requestId);
        CallInfo failure = failureOf(reply);
        return failure != null ? failure : CallInfo.success(reply.status, reply.requestId);
    }

    /** Asks one question, limited to the given scope. There is no way to ask without one (BR21.5). */
    public AskResult ask(QuestionScope scope, String question, String requestId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("question", question);
        payload.put("documentIds", scope.documentIds());
        String json = MAPPER.writeValueAsString(payload);
        HttpRequest.Builder builder = request("/api/v1/questions")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        Reply reply = exchange(builder, questionLimit, requestId);
        CallInfo failure = failureOf(reply);
        if (failure != null) {
            return new AskResult(failure, null);
        }
        AnswerView view = answerView(parse(reply));
        return view == null
                ? new AskResult(unreadable(reply), null)
                : new AskResult(CallInfo.success(reply.status, reply.requestId), view);
    }

    // ---- Result types ------------------------------------------------------------------------------------------

    /** The result of an upload. */
    public record UploadResult(CallInfo info, String documentId, String existingDocumentId) {}

    /** The status of one document: {@code status} is pending, processing, ready or failed. */
    public record DocumentState(CallInfo info, String status, String failureReason) {}

    /** The result of a question: the answer view exists only when the call succeeded. */
    public record AskResult(CallInfo info, AnswerView answer) {}

    // ---- Reading bodies ----------------------------------------------------------------------------------------

    private static AnswerView answerView(JsonNode json) {
        if (json == null || !json.path("answered").isBoolean()) {
            return null;
        }
        List<Citation> citations = new ArrayList<>();
        JsonNode list = json.path("citations");
        if (list.isArray()) {
            for (JsonNode node : list) {
                String id = uuidField(node, "documentId");
                if (id == null || !node.path("page").isInt()) {
                    return null;
                }
                citations.add(new Citation(id, node.path("page").intValue()));
            }
        } else if (!list.isMissingNode() && !list.isNull()) {
            return null;
        }
        return new AnswerView(json.path("answered").booleanValue(), citations);
    }

    /** A well-formed id, lower-cased so that ids compare the same however the service spells them. */
    private static String uuidField(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isString() || !UUID_TEXT.matcher(value.stringValue()).matches()) {
            return null;
        }
        return value.stringValue().toLowerCase(Locale.ROOT);
    }

    private static JsonNode parse(Reply reply) {
        if (reply.body == null) {
            return null;
        }
        try {
            JsonNode node = MAPPER.readTree(reply.body);
            return node == null || node.isMissingNode() ? null : node;
        } catch (JacksonException e) {
            return null;
        }
    }

    /** Turns a failed or non-2xx reply into a {@link CallInfo}; {@code null} means a 2xx with a body to read. */
    private static CallInfo failureOf(Reply reply) {
        if (reply.failure != null) {
            return CallInfo.of(reply.failure, reply.status, reply.failure.name(), reply.requestId);
        }
        int status = reply.status;
        if (status >= 200 && status < 300) {
            return reply.body == null ? unreadable(reply) : null;
        }
        if (status >= 300 && status < 400) {
            return CallInfo.of(CallKind.HTTP_ERROR, status, "REDIRECT_REFUSED", reply.requestId);
        }
        String code = "HTTP_" + status;
        JsonNode json = parse(reply);
        if (json != null && json.path("code").isString()) {
            String candidate = json.path("code").stringValue();
            code = ERROR_CODE.matcher(candidate).matches() ? candidate : "UNKNOWN_CODE";
        }
        return CallInfo.of(CallKind.HTTP_ERROR, status, code, reply.requestId);
    }

    private static CallInfo unreadable(Reply reply) {
        return CallInfo.of(CallKind.UNREADABLE_RESPONSE, reply.status, "UNREADABLE_RESPONSE", reply.requestId);
    }

    // ---- The exchange: one task, one deadline ------------------------------------------------------------------

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(base + path)).header("Accept", "application/json");
    }

    private static String checkedId(String documentId) {
        if (documentId == null || !UUID_TEXT.matcher(documentId).matches()) {
            throw new IllegalArgumentException("not a document id");
        }
        return documentId;
    }

    private Reply exchange(HttpRequest.Builder builder, Duration limit, String requestId) {
        if (requestId == null || !REQUEST_ID.matcher(requestId).matches()) {
            throw new IllegalArgumentException("request id must match [A-Za-z0-9._-]{1,64}");
        }
        // The task deadline below is the real limit; the request's own timeout is only a backstop just after it.
        HttpRequest request = builder.timeout(limit.plusSeconds(5))
                .header("X-API-Key", key.value())
                .header("X-Request-Id", requestId)
                .build();
        OpenStream open = new OpenStream();
        Future<Reply> task = executor.submit(() -> send(request, open));
        try {
            return task.get(limit.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            task.cancel(true);
            open.close();
            return Reply.failed(CallKind.CLIENT_TIMEOUT, 0, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            task.cancel(true);
            open.close();
            return Reply.failed(CallKind.CLIENT_TIMEOUT, 0, null);
        } catch (ExecutionException e) {
            return Reply.failed(CallKind.UNREACHABLE, 0, null);
        }
    }

    /** Runs inside the task: send, then read the body through a reader that stops at 1 MiB. */
    private Reply send(HttpRequest request, OpenStream open) {
        HttpResponse<InputStream> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (HttpConnectTimeoutException e) {
            return Reply.failed(CallKind.UNREACHABLE, 0, null);
        } catch (HttpTimeoutException e) {
            return Reply.failed(CallKind.CLIENT_TIMEOUT, 0, null);
        } catch (IOException e) {
            return Reply.failed(CallKind.UNREACHABLE, 0, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Reply.failed(CallKind.CLIENT_TIMEOUT, 0, null);
        }
        int status = response.statusCode();
        String requestId = response.headers()
                .firstValue("X-Request-Id")
                .filter(value -> REQUEST_ID.matcher(value).matches())
                .orElse(null);
        InputStream stream = response.body();
        open.set(stream);
        try {
            byte[] bytes = stream.readNBytes(MAX_BODY_BYTES + 1);
            if (bytes.length > MAX_BODY_BYTES) {
                return Reply.failed(CallKind.UNREADABLE_RESPONSE, status, requestId);
            }
            return new Reply(status, bytes, null, requestId);
        } catch (IOException e) {
            return Reply.failed(CallKind.UNREADABLE_RESPONSE, status, requestId);
        } finally {
            open.close();
        }
    }

    private static byte[] multipart(String boundary, String fileName, byte[] pdf) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(pdf.length + 512);
        String head = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"" + fileName + "\"\r\n"
                + "Content-Type: application/pdf\r\n\r\n";
        out.writeBytes(head.getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(pdf);
        out.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
        return out.toByteArray();
    }

    /** The response stream of the call in flight, so the deadline can close it. */
    private static final class OpenStream {
        private volatile InputStream stream;

        void set(InputStream value) {
            this.stream = value;
        }

        void close() {
            InputStream current = stream;
            if (current != null) {
                try {
                    current.close();
                } catch (IOException ignored) {
                    // closing only releases the connection; nothing else depends on it
                }
            }
        }
    }

    /** One finished exchange: the status, the body (null when unreadable) and how it failed, if it did. */
    private record Reply(int status, byte[] body, CallKind failure, String requestId) {

        static Reply failed(CallKind kind, int status, String requestId) {
            return new Reply(status, null, kind, requestId);
        }
    }
}
