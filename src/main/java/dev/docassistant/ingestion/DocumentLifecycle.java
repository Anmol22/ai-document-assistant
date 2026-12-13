package dev.docassistant.ingestion;

import dev.docassistant.documents.Document;
import dev.docassistant.index.ChunkToStore;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The document status writes the ingestion worker and startup recovery need, implemented by {@code
 * DocumentLibrary}. The queue depends on this port rather than on the library, so the library can depend on the
 * queue for {@code enqueue} without a bean cycle.
 */
public interface DocumentLifecycle {

    /** Moves a {@code pending} document to {@code processing}; false when it is gone or not pending (BR15.3). */
    boolean claim(UUID id);

    /** Whether the document still exists and is {@code processing}: a primary-key status read (BR15.4). */
    boolean stillProcessing(UUID id);

    /**
     * Locks the row; if it is still {@code processing}, stores every chunk and switches to {@code ready} in one
     * transaction (u1 BR3.1, NFR5.7).
     *
     * @return false, with nothing stored, when the row is gone or no longer processing (a cancellation)
     */
    boolean completeReady(UUID id, int pageCount, List<ChunkToStore> chunks);

    /** Fails a pending or processing document with a typed reason; false when it is in neither state. */
    boolean markFailed(UUID id, Document.FailureReason reason);

    /** The stored file name, for chunk metadata only; empty when the document is gone. Never logged. */
    Optional<String> fileName(UUID id);

    /**
     * In one transaction, removes the chunks of every {@code pending} or {@code processing} document and fails
     * it with {@code INTERRUPTED} (BR14.1).
     *
     * @return the IDs that were failed
     */
    List<UUID> failAllUnfinished();
}
