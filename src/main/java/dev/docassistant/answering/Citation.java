package dev.docassistant.answering;

import java.util.UUID;

/**
 * One supporting source of an answer, built only from a referenced chunk's stored metadata (BR4.3).
 * It deliberately has no score (BR4.5).
 */
public record Citation(UUID documentId, String fileName, int page, String excerpt) {

    /** Never prints the excerpt or the file name (NFR8.1). */
    @Override
    public String toString() {
        return "Citation[documentId=" + documentId + ", page=" + page + "]";
    }
}
