package dev.docassistant.operations;

/**
 * The error catalogue (contract C2). Codes are stable within {@code /api/v1}: a code is never renamed,
 * renumbered or removed. The title and detail are fixed texts: they never carry a file name or document, chunk
 * or question text.
 */
public enum ErrorCode {
    LLM_UNAVAILABLE(503, "Language model unavailable", "The language model is unavailable. Try again later."),
    LLM_BUSY(429, "Language model busy", "The language model is busy with another question. Retry shortly."),
    DOCUMENT_NOT_FOUND(404, "Document not found", "No document exists with this identifier."),
    INVALID_QUESTION(400, "Invalid question", "The question request is not valid."),
    UNKNOWN_DOCUMENT_IDS(400, "Unknown document IDs", "Some documentIds do not exist."),
    MALFORMED_REQUEST(400, "Malformed request", "The request body is not valid JSON for this endpoint."),
    MISSING_FILE(400, "Missing file", "The request has no file part named file."),
    EMPTY_UPLOAD(400, "Empty upload", "The uploaded file is empty."),
    /** The response detail names the limit in MB (see {@link ProblemHandler#fileTooLargeDetail}). */
    FILE_TOO_LARGE(413, "File too large", "The file is larger than the upload size limit."),
    UNSUPPORTED_MEDIA_TYPE(415, "Unsupported media type", "Only PDF files are accepted."),
    /** Carries the {@code existingDocumentId} property. */
    DUPLICATE_DOCUMENT(409, "Duplicate document", "A document with the same content already exists."),
    INTERNAL_ERROR(500, "Internal error", "The request could not be completed. Try again later."),
    /** u4: no key, or a wrong one; the answer never says which (BR16.4). */
    UNAUTHORIZED(401, "Unauthorized", "A valid API key is required."),
    /** u4: a valid key, and no endpoint at this path (BR19.4). */
    NOT_FOUND(404, "Not found", "No endpoint exists at this path."),
    /** u4: the path exists, but not for this method (BR19.4); the answer carries an {@code Allow} header. */
    METHOD_NOT_ALLOWED(405, "Method not allowed", "This method is not supported for this path.");

    private final int status;
    private final String title;
    private final String detail;

    ErrorCode(int status, String title, String detail) {
        this.status = status;
        this.title = title;
        this.detail = detail;
    }

    public int status() {
        return status;
    }

    public String title() {
        return title;
    }

    public String detail() {
        return detail;
    }
}
