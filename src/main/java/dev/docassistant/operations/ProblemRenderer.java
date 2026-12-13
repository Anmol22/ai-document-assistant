package dev.docassistant.operations;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * The one renderer for every failure (BR19.1, NFR7.17, NFR12.17): RFC 9457 Problem Details with the fields
 * {@code type}, {@code title}, {@code status}, {@code detail}, {@code code}, {@code requestId} and {@code
 * instance} (the request path only, never the query string).
 *
 * <ul>
 *   <li>{@link #render} serves the controller advice.
 *   <li>{@link #json} and {@link #write} serve a servlet filter that answers before Spring MVC runs (the key
 *       check, the question body-size limit). They build the body with a string builder and explicit escaping,
 *       so there is no serializer that can fail.
 * </ul>
 *
 * The {@code requestId} always equals the {@code X-Request-Id} response header. The detail is the code's fixed
 * text, or text built from a configured limit or a field name; it never comes from input.
 */
public final class ProblemRenderer {

    static final String TYPE_PREFIX = "urn:docassistant:problem:";

    /** What an answer carries when even the renderer failed (BR19.3, NFR12.17). */
    static final String FALLBACK_REQUEST_ID = "-";

    private ProblemRenderer() {}

    /** The request ID of this request: the filter's, or a generated one that is also set as the header. */
    public static String requestId(HttpServletRequest request, HttpServletResponse response) {
        Object attribute = request.getAttribute(RequestIdFilter.ATTRIBUTE);
        String id;
        if (attribute instanceof String existing && RequestIdFilter.isValid(existing)) {
            id = existing;
        } else {
            id = RequestIdFilter.generate();
            request.setAttribute(RequestIdFilter.ATTRIBUTE, id);
        }
        if (response.getHeader(RequestIdFilter.HEADER) == null) {
            response.setHeader(RequestIdFilter.HEADER, id);
        }
        return id;
    }

    /** The advice's answer. Adds {@code Retry-After} for {@code LLM_BUSY}. */
    public static ResponseEntity<ProblemDetail> render(
            ErrorCode code,
            String detail,
            Map<String, Object> properties,
            HttpServletRequest request,
            HttpServletResponse response) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(code.status()), detail);
        problem.setTitle(code.title());
        problem.setType(URI.create(type(code)));
        problem.setProperty("code", code.name());
        problem.setProperty("requestId", requestId(request, response));
        URI instance = instance(request.getRequestURI());
        if (instance != null) {
            problem.setInstance(instance);
        }
        properties.forEach(problem::setProperty);
        ResponseEntity.BodyBuilder answer =
                ResponseEntity.status(code.status()).contentType(MediaType.APPLICATION_PROBLEM_JSON);
        if (code == ErrorCode.LLM_BUSY) {
            answer.header(HttpHeaders.RETRY_AFTER, ProblemHandler.RETRY_AFTER_SECONDS);
        }
        return answer.body(problem);
    }

    /** The problem body for a filter, as JSON text. Only fixed texts, the request ID and the path go in it. */
    public static String json(ErrorCode code, String requestId, String instance) {
        StringBuilder body = new StringBuilder(256);
        body.append("{\"type\":\"").append(type(code)).append('"');
        body.append(",\"title\":\"").append(escape(code.title())).append('"');
        body.append(",\"status\":").append(code.status());
        body.append(",\"detail\":\"").append(escape(code.detail())).append('"');
        body.append(",\"code\":\"").append(code.name()).append('"');
        body.append(",\"requestId\":\"").append(escape(requestId)).append('"');
        if (instance != null) {
            body.append(",\"instance\":\"").append(escape(instance)).append('"');
        }
        return body.append('}').toString();
    }

    /**
     * Answers from a servlet filter: the code's status, {@code application/problem+json}, the request ID header
     * and the {@link #json} body.
     */
    public static void write(HttpServletRequest request, HttpServletResponse response, ErrorCode code)
            throws IOException {
        String requestId = requestId(request, response);
        response.setStatus(code.status());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        URI instance = instance(request.getRequestURI());
        response.getWriter().write(json(code, requestId, instance == null ? null : instance.toASCIIString()));
    }

    static String type(ErrorCode code) {
        return TYPE_PREFIX + code.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /** The request path as a URI reference, or null when it cannot be written as one. */
    private static URI instance(String path) {
        if (path == null || !path.startsWith("/")) {
            return null;
        }
        try {
            return new URI(null, null, path, null);
        } catch (URISyntaxException | RuntimeException e) {
            return null;
        }
    }

    static String escape(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                default -> {
                    if (c < 0x20 || c == 0x7f || c == 0x2028 || c == 0x2029) {
                        sb.append("\\u%04x".formatted((int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
