package dev.docassistant.ingestion;

import dev.docassistant.index.ChunkToStore;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** The outcome of processing one PDF (contract C3, changed by u3: see ADR-0006). */
public sealed interface IngestionResult {

    /** Every chunk embedded and ready to store, plus the physical page count. */
    record Ready(int pageCount, List<ChunkToStore> chunks) implements IngestionResult {

        public Ready {
            chunks = List.copyOf(chunks);
        }

        @Override
        public String toString() {
            return "Ready[pageCount=" + pageCount + ", chunks=" + chunks.size() + "]";
        }
    }

    /**
     * The PDF could not be used; nothing was stored.
     *
     * @param reason why
     * @param limit the extraction limit that was hit, for {@link Reason#UNREADABLE_PDF} only; otherwise null
     */
    record Failed(Reason reason, ExtractionLimitException.Limit limit) implements IngestionResult {

        public Failed {
            Objects.requireNonNull(reason, "reason");
            if (limit != null && reason != Reason.UNREADABLE_PDF) {
                throw new IllegalArgumentException("Only UNREADABLE_PDF carries a limit");
            }
        }

        public Failed(Reason reason) {
            this(reason, null);
        }
    }

    /** The document stopped being wanted (deleted) during the given phase; nothing was stored. */
    record Cancelled(Phase phase) implements IngestionResult {

        public Cancelled {
            Objects.requireNonNull(phase, "phase");
        }
    }

    /** Why ingestion produced nothing to store. The names match {@code Document.FailureReason}. */
    enum Reason {
        UNREADABLE_PDF,
        NO_EXTRACTABLE_TEXT,
        EMBEDDING_UNAVAILABLE
    }

    /** Where a cancelled run stopped. */
    enum Phase {
        EXTRACTING,
        EMBEDDING;

        /** The value written to the {@code phase} log field. */
        public String logValue() {
            return name().toLowerCase(Locale.ROOT);
        }
    }
}
