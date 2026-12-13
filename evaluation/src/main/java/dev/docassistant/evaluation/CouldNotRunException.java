package dev.docassistant.evaluation;

/**
 * The run cannot ask all its questions (BR24.6). The message is one line built from setting names, sample file names,
 * case ids and stable error codes only, never from a value, a question or any response text.
 */
public final class CouldNotRunException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String requestId;

    public CouldNotRunException(String message) {
        this(message, null);
    }

    public CouldNotRunException(String message, String requestId) {
        super(message);
        this.requestId = requestId;
    }

    /** The response request id of the failing call, when there was one; otherwise {@code null}. */
    public String requestId() {
        return requestId;
    }
}
