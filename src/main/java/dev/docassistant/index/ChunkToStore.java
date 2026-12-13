package dev.docassistant.index;

/**
 * One chunk ready to be stored: page-bound text, its vector, and the name of the embedding model
 * that produced the vector (BR3.2).
 */
public record ChunkToStore(
        String fileName, int page, int chunkIndex, String text, float[] embedding, String embeddingModel) {

    public ChunkToStore {
        if (page < 1) {
            throw new IllegalArgumentException("page must be >= 1");
        }
        if (chunkIndex < 0) {
            throw new IllegalArgumentException("chunkIndex must be >= 0");
        }
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("text must not be blank");
        }
        if (embedding == null || embedding.length == 0) {
            throw new IllegalArgumentException("embedding must not be empty");
        }
        if (embeddingModel == null || embeddingModel.isBlank()) {
            throw new IllegalArgumentException("embeddingModel must not be blank");
        }
    }

    /** Never prints the chunk text, the file name or the vector (NFR8.1). */
    @Override
    public String toString() {
        return "ChunkToStore[page=" + page + ", chunkIndex=" + chunkIndex + ", length=" + text.length() + ", dimension="
                + embedding.length + "]";
    }
}
