package dev.docassistant.documents;

import java.time.Instant;
import java.util.UUID;

/**
 * The {@code Document} schema of contract C1. {@code chunkCount} is an additive u3 field, null until the document
 * is ready.
 */
public record DocumentResponse(
        UUID id,
        String fileName,
        String status,
        Integer pageCount,
        Integer chunkCount,
        String failureReason,
        Instant uploadedAt) {

    static DocumentResponse from(Document document) {
        return new DocumentResponse(
                document.id(),
                document.fileName(),
                document.status().value(),
                document.pageCount(),
                document.chunkCount(),
                document.failureReason() == null
                        ? null
                        : document.failureReason().name(),
                document.uploadedAt());
    }

    /** Never prints the file name (NFR8.1). */
    @Override
    public String toString() {
        return "DocumentResponse[id=" + id + ", status=" + status + "]";
    }
}
