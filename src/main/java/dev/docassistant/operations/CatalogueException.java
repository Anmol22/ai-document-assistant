package dev.docassistant.operations;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Base type of every exception that maps to a catalogue code (contract C2). The message is for logs and must
 * never contain document, chunk or question text; the HTTP response uses only the code's fixed title and
 * detail.
 *
 * <p>A subclass may replace the detail and add problem properties, but only with values built from limits,
 * field names and identifiers the caller sent (for example "question must be at most 2000 characters", or
 * the {@code unknownDocumentIds} list); never with request or document text (u2 security-design section 6).
 */
public abstract class CatalogueException extends RuntimeException {

    private final ErrorCode code;
    private final String detail;
    private final Map<String, Object> properties;

    protected CatalogueException(ErrorCode code, String message, Throwable cause) {
        this(code, message, cause, null, Map.of());
    }

    protected CatalogueException(
            ErrorCode code, String message, Throwable cause, String detail, Map<String, Object> properties) {
        super(message, cause);
        this.code = code;
        this.detail = detail;
        this.properties = Map.copyOf(new LinkedHashMap<>(properties));
    }

    public ErrorCode code() {
        return code;
    }

    /** A detail that replaces the code's fixed one, built from limits and field names only. */
    public Optional<String> detail() {
        return Optional.ofNullable(detail);
    }

    /** Extra problem properties (for example {@code unknownDocumentIds}). */
    public Map<String, Object> properties() {
        return properties;
    }
}
