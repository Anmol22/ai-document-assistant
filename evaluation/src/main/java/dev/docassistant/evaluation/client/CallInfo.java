package dev.docassistant.evaluation.client;

/**
 * What the run keeps of one call, apart from the data it asked for: how it ended, the HTTP status (0 when there was
 * none), a stable error code and the response request id. No free text is ever held (NFR8.23).
 *
 * @param errorCode the Problem Details code, {@code HTTP_<status>}, {@code CLIENT_TIMEOUT},
 *     {@code UNREADABLE_RESPONSE}, {@code UNREACHABLE} or {@code REDIRECT_REFUSED}; {@code null} on success
 * @param requestId the response's {@code X-Request-Id}, when it carried a well-formed one
 */
public record CallInfo(CallKind kind, int httpStatus, String errorCode, String requestId) {

    public boolean ok() {
        return kind == CallKind.SUCCESS;
    }

    static CallInfo success(int status, String requestId) {
        return new CallInfo(CallKind.SUCCESS, status, null, requestId);
    }

    static CallInfo of(CallKind kind, int status, String code, String requestId) {
        return new CallInfo(kind, status, code, requestId);
    }
}
