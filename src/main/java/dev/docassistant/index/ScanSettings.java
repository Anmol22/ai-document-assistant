package dev.docassistant.index;

/**
 * Per-query pgvector HNSW settings for a filtered search (u2 ADR-011, performance-design section 2). They are
 * applied with {@code SET LOCAL} inside the search's own read-only transaction, so they never leak to a pooled
 * connection.
 *
 * @param maxScanTuples {@code hnsw.max_scan_tuples}: how many index tuples an iterative scan may visit
 * @param efSearch {@code hnsw.ef_search}: the candidate list size per scan step
 */
public record ScanSettings(int maxScanTuples, int efSearch) {

    /** The ADR-011 defaults: 200,000 tuples (above the NFR6 bound of about 120,000 chunks) and 100. */
    public static final ScanSettings DEFAULTS = new ScanSettings(200_000, 100);

    public ScanSettings {
        if (maxScanTuples < 1) {
            throw new IllegalArgumentException("maxScanTuples must be >= 1");
        }
        // pgvector accepts hnsw.ef_search from 1 to 1000.
        if (efSearch < 1 || efSearch > 1000) {
            throw new IllegalArgumentException("efSearch must be between 1 and 1000");
        }
    }
}
