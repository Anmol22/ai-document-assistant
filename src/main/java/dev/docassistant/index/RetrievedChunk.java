package dev.docassistant.index;

import java.util.UUID;

/**
 * A chunk returned by similarity search. {@code score} (cosine similarity, higher is closer) stays
 * inside the service and is never part of an answer (BR4.5).
 */
public record RetrievedChunk(UUID chunkId, UUID documentId, String fileName, int page, String text, double score) {

    /** Never prints the chunk text or the file name (NFR8.1). */
    @Override
    public String toString() {
        return "RetrievedChunk[chunkId=" + chunkId + ", documentId=" + documentId + ", page=" + page + ", score="
                + score + "]";
    }
}
