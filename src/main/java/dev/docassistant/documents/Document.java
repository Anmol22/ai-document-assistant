package dev.docassistant.documents;

import java.time.Instant;
import java.util.UUID;

/**
 * One uploaded PDF and its processing lifecycle (entities.md: Document). {@code fileName} is metadata only and
 * is never used as a file-system path (BR1.2, NFR7.5). {@code chunkCount} is written by the ready transaction
 * (u3, migration V2) and is null until then.
 */
public record Document(
        UUID id,
        String fileName,
        String contentHash,
        long sizeBytes,
        Status status,
        FailureReason failureReason,
        Integer pageCount,
        Integer chunkCount,
        Instant uploadedAt,
        Instant updatedAt) {

    /** Lifecycle states (BR1.3). The database stores {@link #value()}. */
    public enum Status {
        PENDING("pending"),
        PROCESSING("processing"),
        READY("ready"),
        FAILED("failed");

        private final String value;

        Status(String value) {
            this.value = value;
        }

        public String value() {
            return value;
        }

        static Status fromValue(String value) {
            for (Status status : values()) {
                if (status.value.equals(value)) {
                    return status;
                }
            }
            throw new IllegalArgumentException("Unknown document status: " + value);
        }
    }

    /** Typed failure reasons; there is no generic reason. The database stores {@link #name()}. */
    public enum FailureReason {
        NO_EXTRACTABLE_TEXT,
        UNREADABLE_PDF,
        EMBEDDING_UNAVAILABLE,
        INTERRUPTED
    }

    /** Never prints the file name (NFR8.1). */
    @Override
    public String toString() {
        return "Document[id=" + id + ", status=" + status + ", failureReason=" + failureReason + ", pageCount="
                + pageCount + ", chunkCount=" + chunkCount + "]";
    }
}
