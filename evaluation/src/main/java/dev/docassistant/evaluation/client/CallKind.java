package dev.docassistant.evaluation.client;

/** How one call to the service ended. */
public enum CallKind {
    /** A 2xx answer whose body could be read as the operation needs. */
    SUCCESS,
    /** Any other HTTP answer, including a refused redirect. */
    HTTP_ERROR,
    /** The call's single deadline passed before the whole answer was read. */
    CLIENT_TIMEOUT,
    /** An answer whose body was too long, cut short, not valid JSON or missing a needed field. */
    UNREADABLE_RESPONSE,
    /** No answer at all: connection refused, reset, or a malformed reply before the headers. */
    UNREACHABLE
}
