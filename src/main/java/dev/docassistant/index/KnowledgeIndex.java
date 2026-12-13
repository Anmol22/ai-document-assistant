package dev.docassistant.index;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Stores page-bound chunks with their embeddings and finds the most similar ones (contract C3). Every
 * write joins the caller's transaction, so chunks and the document's switch to ready commit together
 * (BR3.1, NFR5.2).
 */
public interface KnowledgeIndex {

    /** Stores every chunk of a document. Joins the caller's transaction. */
    void storeAll(UUID documentId, List<ChunkToStore> chunks);

    /** Removes every chunk of a document. Joins the caller's transaction. */
    void removeAll(UUID documentId);

    /**
     * Up to {@code topK} chunks of the given ready documents closest to {@code query} by cosine distance,
     * closest first (u2 BR7.4). The scope is always explicit: an empty set returns an empty list without a
     * query, so the readiness rule (BR7.2) cannot be bypassed by passing "no filter". The HNSW index keeps
     * scanning iteratively (ADR-011) so a narrow filter still returns {@code topK} rows when they exist.
     */
    List<RetrievedChunk> search(float[] query, int topK, Set<UUID> readyIds, ScanSettings settings);

    /** {@link #search(float[], int, Set, ScanSettings)} with {@link ScanSettings#DEFAULTS}. */
    default List<RetrievedChunk> search(float[] query, int topK, Set<UUID> readyIds) {
        return search(query, topK, readyIds, ScanSettings.DEFAULTS);
    }

    boolean isEmpty();

    /** The dimension of the {@code chunks.embedding} column, read from the database catalogue. */
    int columnDimension();

    /** Every embedding model name recorded on a stored chunk. */
    Set<String> storedEmbeddingModels();
}
