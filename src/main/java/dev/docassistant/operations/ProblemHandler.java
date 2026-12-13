package dev.docassistant.operations;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.FieldError;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * The central error handler (contract C2, BR19.1 to BR19.4): RFC 9457 Problem Details through {@link
 * ProblemRenderer}. The response carries the code's fixed title, its fixed detail (or a subclass's detail built
 * from limits and field names only), a {@code code} and the {@code requestId}; never the exception message, a
 * stack trace or an exception class name, so it can never echo question or document text.
 *
 * <ul>
 *   <li>{@code LLM_BUSY} adds {@code Retry-After: 5} (u2 reliability-design section 2).
 *   <li>An unreadable body or a wrongly typed value (a non-UUID document ID) is {@code MALFORMED_REQUEST}.
 *   <li>A bean-validation failure on a request body is {@code INVALID_QUESTION}, naming the field; the
 *       question request is the only validated request body in the API (BR6.1).
 *   <li>A multipart body the container refused for its size is {@code FILE_TOO_LARGE} naming the configured
 *       limit; a missing {@code file} part is {@code MISSING_FILE} (u3 BR11.1, BR11.2).
 *   <li>A request for a path with no endpoint is {@code NOT_FOUND}; a known path with an unsupported method is
 *       {@code METHOD_NOT_ALLOWED} with an {@code Allow} header (BR19.4). Both happen only after the key check.
 *   <li>Any other Spring MVC request error (an unsupported content type, a missing parameter) is {@code
 *       MALFORMED_REQUEST}; any other exception is {@code INTERNAL_ERROR}, logged by where it happened and
 *       never by what it said (BR17.4).
 * </ul>
 */
@RestControllerAdvice
public class ProblemHandler {

    static final String RETRY_AFTER_SECONDS = "5";

    /** How many stack frames the catch-all logs (BR17.4). */
    static final int LOGGED_FRAMES = 5;

    /** The answer when even rendering failed (NFR12.17): a constant, with a fixed placeholder request ID. */
    static final String FALLBACK_BODY =
            ProblemRenderer.json(ErrorCode.INTERNAL_ERROR, ProblemRenderer.FALLBACK_REQUEST_ID, null);

    private static final Logger LOG = LoggerFactory.getLogger(ProblemHandler.class);
    private static final long BYTES_PER_MB = 1024L * 1024L;

    private final DataSize maxUploadSize;

    public ProblemHandler(@Value("${ingestion.max-upload-size:50MB}") String maxUploadSize) {
        this.maxUploadSize = DataSize.parse(maxUploadSize);
    }

    /** "The file is larger than the 50 MB limit." Built from the configured limit only (BR11.2). */
    public static String fileTooLargeDetail(DataSize limit) {
        long bytes = limit.toBytes();
        String size = bytes % BYTES_PER_MB == 0 ? (bytes / BYTES_PER_MB) + " MB" : bytes + " bytes";
        return "The file is larger than the " + size + " limit.";
    }

    /**
     * The container refused the multipart body (over {@code max-file-size} or {@code max-request-size}). The
     * exception message is never used: it is replaced by the configured limit (BR11.2, NFR7.6).
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ProblemDetail> tooLarge(
            MaxUploadSizeExceededException exception, HttpServletRequest request, HttpServletResponse response) {
        LOG.info("document.rejected code={} sizeBytes=-", ErrorCode.FILE_TOO_LARGE);
        return ProblemRenderer.render(
                ErrorCode.FILE_TOO_LARGE, fileTooLargeDetail(maxUploadSize), Map.of(), request, response);
    }

    /** A multipart request without the {@code file} part (BR11.1); any other missing part is malformed. */
    @ExceptionHandler(MissingServletRequestPartException.class)
    ResponseEntity<ProblemDetail> missingPart(
            MissingServletRequestPartException exception, HttpServletRequest request, HttpServletResponse response) {
        ErrorCode code =
                "file".equals(exception.getRequestPartName()) ? ErrorCode.MISSING_FILE : ErrorCode.MALFORMED_REQUEST;
        LOG.info("request.rejected code={}", code);
        return ProblemRenderer.render(code, code.detail(), Map.of(), request, response);
    }

    @ExceptionHandler(CatalogueException.class)
    ResponseEntity<ProblemDetail> handle(
            CatalogueException exception, HttpServletRequest request, HttpServletResponse response) {
        ErrorCode code = exception.code();
        LOG.warn("request.failed code={} status={}", code, code.status());
        return ProblemRenderer.render(
                code, exception.detail().orElse(code.detail()), exception.properties(), request, response);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ProblemDetail> malformed(
            Exception exception, HttpServletRequest request, HttpServletResponse response) {
        LOG.info(
                "request.rejected code={} error={}",
                ErrorCode.MALFORMED_REQUEST,
                exception.getClass().getSimpleName());
        return ProblemRenderer.render(
                ErrorCode.MALFORMED_REQUEST, ErrorCode.MALFORMED_REQUEST.detail(), Map.of(), request, response);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ProblemDetail> invalid(
            MethodArgumentNotValidException exception, HttpServletRequest request, HttpServletResponse response) {
        FieldError field = exception.getBindingResult().getFieldError();
        String detail = field == null ? ErrorCode.INVALID_QUESTION.detail() : describe(field);
        LOG.info(
                "question.rejected code={} field={}",
                ErrorCode.INVALID_QUESTION,
                field == null ? "-" : field.getField());
        return ProblemRenderer.render(ErrorCode.INVALID_QUESTION, detail, Map.of(), request, response);
    }

    /** No endpoint at this path (BR19.4). Only reachable with a valid key, because the key check comes first. */
    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ProblemDetail> notFound(
            NoResourceFoundException exception, HttpServletRequest request, HttpServletResponse response) {
        LOG.info("request.rejected code={}", ErrorCode.NOT_FOUND);
        return ProblemRenderer.render(ErrorCode.NOT_FOUND, ErrorCode.NOT_FOUND.detail(), Map.of(), request, response);
    }

    /** The path exists but not for this method (BR19.4); lists the supported methods in {@code Allow}. */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ProblemDetail> methodNotAllowed(
            HttpRequestMethodNotSupportedException exception,
            HttpServletRequest request,
            HttpServletResponse response) {
        LOG.info("request.rejected code={}", ErrorCode.METHOD_NOT_ALLOWED);
        ResponseEntity<ProblemDetail> answer = ProblemRenderer.render(
                ErrorCode.METHOD_NOT_ALLOWED, ErrorCode.METHOD_NOT_ALLOWED.detail(), Map.of(), request, response);
        Set<HttpMethod> supported = exception.getSupportedHttpMethods();
        if (supported == null || supported.isEmpty()) {
            return answer;
        }
        HttpHeaders headers = new HttpHeaders();
        headers.putAll(answer.getHeaders());
        headers.add(
                HttpHeaders.ALLOW,
                supported.stream().map(HttpMethod::name).sorted().collect(Collectors.joining(", ")));
        return new ResponseEntity<>(answer.getBody(), headers, answer.getStatusCode());
    }

    /**
     * Everything nobody mapped (BR19.4, BR17.4). A Spring MVC request error with a 4xx status (an unsupported
     * content type, a missing parameter) is the caller's mistake and answers {@code MALFORMED_REQUEST}; any other
     * exception answers {@code INTERNAL_ERROR}. The log line names the exception class and the top five frames
     * only: the message of the exception, of its cause and of anything suppressed is never read, and the
     * exception is never handed to the logger, which would print its message and trace.
     *
     * <p>If building the answer fails, a constant {@code INTERNAL_ERROR} body is written (NFR12.17).
     */
    @ExceptionHandler(Exception.class)
    ResponseEntity<?> unexpected(Exception exception, HttpServletRequest request, HttpServletResponse response) {
        try {
            if (exception instanceof ErrorResponse errorResponse
                    && errorResponse.getStatusCode().is4xxClientError()) {
                LOG.info(
                        "request.rejected code={} error={}",
                        ErrorCode.MALFORMED_REQUEST,
                        exception.getClass().getSimpleName());
                return ProblemRenderer.render(
                        ErrorCode.MALFORMED_REQUEST, ErrorCode.MALFORMED_REQUEST.detail(), Map.of(), request, response);
            }
            String requestId = ProblemRenderer.requestId(request, response);
            LOG.error(
                    "request.error requestId={} class={} frames={}",
                    requestId,
                    exception.getClass().getName(),
                    frames(exception));
            return ProblemRenderer.render(
                    ErrorCode.INTERNAL_ERROR, ErrorCode.INTERNAL_ERROR.detail(), Map.of(), request, response);
        } catch (RuntimeException failure) {
            LOG.error("request.error.render class={}", failure.getClass().getName());
            return ResponseEntity.status(ErrorCode.INTERNAL_ERROR.status())
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(FALLBACK_BODY);
        }
    }

    /** The top frames as {@code Class.method:line}, formatted here; never the exception message (BR17.4). */
    static String frames(Throwable exception) {
        StackTraceElement[] trace = exception.getStackTrace();
        if (trace == null || trace.length == 0) {
            return "-";
        }
        StringBuilder frames = new StringBuilder();
        for (int i = 0; i < Math.min(LOGGED_FRAMES, trace.length); i++) {
            if (i > 0) {
                frames.append(' ');
            }
            frames.append(trace[i].getClassName())
                    .append('.')
                    .append(trace[i].getMethodName())
                    .append(':')
                    .append(trace[i].getLineNumber());
        }
        return frames.toString();
    }

    /** "question must not be blank": the field name and a fixed phrase per constraint, never the value. */
    static String describe(FieldError field) {
        String constraint = field.getCode() == null ? "" : field.getCode();
        String phrase = switch (constraint) {
            case "NotBlank" -> "must not be blank";
            case "NotNull" -> "is required";
            case "NotEmpty" -> "must not be empty";
            case "Size" -> "has an invalid length";
            default -> "is not valid";
        };
        return field.getField() + " " + phrase;
    }

    /**
     * The same problem body as JSON text for a code, with the placeholder request ID. Kept for callers that have
     * no request at hand; a servlet filter should use {@link ProblemRenderer#write}.
     */
    public static String problemJson(ErrorCode code) {
        return ProblemRenderer.json(code, ProblemRenderer.FALLBACK_REQUEST_ID, null);
    }
}
