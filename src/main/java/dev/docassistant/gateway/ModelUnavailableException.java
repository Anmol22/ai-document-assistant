package dev.docassistant.gateway;

import dev.docassistant.operations.CatalogueException;
import dev.docassistant.operations.ErrorCode;
import java.util.Locale;
import java.util.Objects;

/**
 * LM Studio could not serve a chat or embedding call (contract C2: {@code LLM_UNAVAILABLE}, 503). The message
 * is a fixed text written by the gateway; the SDK's own exception message is never copied into it, because a
 * server error body could echo prompt text (u2 security-design section 6).
 */
public class ModelUnavailableException extends CatalogueException {

    /** Why the call failed (u2 reliability-design section 1). */
    public enum Kind {
        /** A read, write or overall call timeout. Never retried. */
        TIMEOUT,
        /** Refused, no route, or a connect timeout, after the gateway's retries. */
        CONNECTION,
        /** LM Studio answered with a non-success HTTP status (a redirect included). Never retried. */
        HTTP_STATUS,
        /** The response could not be read or was missing what the call needs. Never retried. */
        MALFORMED;

        /** The value written to the {@code kind} log field. */
        public String logValue() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private final Kind kind;

    public ModelUnavailableException(Kind kind, String message, Throwable cause) {
        super(ErrorCode.LLM_UNAVAILABLE, message, cause);
        this.kind = Objects.requireNonNull(kind, "kind");
    }

    /** A connection failure; kept for callers and test doubles that have no finer kind. */
    public ModelUnavailableException(String message, Throwable cause) {
        this(Kind.CONNECTION, message, cause);
    }

    public Kind kind() {
        return kind;
    }
}
