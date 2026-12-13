package dev.docassistant.ingestion;

/** A page-bound chunk before it is embedded (BR2.2). {@code chunkIndex} is the order within its page. */
public record ChunkDraft(int pageNumber, int chunkIndex, String text) {

    /** Never prints the chunk text (NFR8.1). */
    @Override
    public String toString() {
        return "ChunkDraft[pageNumber=" + pageNumber + ", chunkIndex=" + chunkIndex + ", length=" + text.length() + "]";
    }
}
