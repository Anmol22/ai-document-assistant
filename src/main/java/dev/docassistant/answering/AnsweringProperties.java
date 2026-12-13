package dev.docassistant.answering;

import dev.docassistant.index.ScanSettings;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Question-answering settings (u2 entities.md: AnsweringSettings), all external configuration.
 *
 * @param topK the number of chunks retrieved per question, 1 to 20 (BR4.1, BR7.4)
 * @param excerptLength the maximum citation excerpt length in characters (BR4.3)
 * @param relevanceThreshold the minimum cosine similarity for a chunk to become a Source, 0 to 1 (BR7.5);
 *     recalibrated from the evaluation run before release
 * @param maxDocumentIds the most distinct {@code documentIds} a question may name (BR6.3)
 * @param search the per-query HNSW scan settings (ADR-011)
 */
@ConfigurationProperties("answering")
public record AnsweringProperties(
        @DefaultValue("5") int topK,
        @DefaultValue("200") int excerptLength,
        @DefaultValue("0.55") double relevanceThreshold,
        @DefaultValue("100") int maxDocumentIds,
        @DefaultValue Search search) {

    /** The maximum {@code topK}, so a prompt holds at most 20 sources (NFR1.5). */
    static final int MAX_TOP_K = 20;

    /**
     * HNSW scan settings for filtered search (ADR-011).
     *
     * @param maxScanTuples {@code hnsw.max_scan_tuples}
     * @param efSearch {@code hnsw.ef_search}
     */
    public record Search(
            @DefaultValue("200000") int maxScanTuples,
            @DefaultValue("100") int efSearch) {

        public Search {
            if (maxScanTuples < 1) {
                throw new IllegalArgumentException("answering.search.max-scan-tuples must be >= 1");
            }
            if (efSearch < 1 || efSearch > 1000) {
                throw new IllegalArgumentException("answering.search.ef-search must be between 1 and 1000");
            }
        }

        ScanSettings toScanSettings() {
            return new ScanSettings(maxScanTuples, efSearch);
        }
    }

    public AnsweringProperties {
        if (topK < 1 || topK > MAX_TOP_K) {
            throw new IllegalArgumentException("answering.top-k must be between 1 and " + MAX_TOP_K);
        }
        if (excerptLength < 1) {
            throw new IllegalArgumentException("answering.excerpt-length must be >= 1");
        }
        if (Double.isNaN(relevanceThreshold) || relevanceThreshold < 0.0 || relevanceThreshold > 1.0) {
            throw new IllegalArgumentException("answering.relevance-threshold must be between 0 and 1");
        }
        if (maxDocumentIds < 1) {
            throw new IllegalArgumentException("answering.max-document-ids must be >= 1");
        }
        if (search == null) {
            search = new Search(ScanSettings.DEFAULTS.maxScanTuples(), ScanSettings.DEFAULTS.efSearch());
        }
    }

    /** The defaults of every setting, for tests and tools. */
    public static AnsweringProperties defaults() {
        return new AnsweringProperties(5, 200, 0.55, 100, null);
    }
}
