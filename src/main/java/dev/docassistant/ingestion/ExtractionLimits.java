package dev.docassistant.ingestion;

import java.time.Duration;

/**
 * The hostile-PDF limits of one extraction (ADR-0006; security-design §5).
 *
 * @param maxPages the most pages a PDF may have, checked before any text is extracted
 * @param maxChars the most characters the whole extraction may produce
 * @param timeout how long one extraction may take
 */
public record ExtractionLimits(int maxPages, long maxChars, Duration timeout) {

    public ExtractionLimits {
        if (maxPages <= 0) {
            throw new IllegalArgumentException("maxPages must be > 0");
        }
        if (maxChars <= 0) {
            throw new IllegalArgumentException("maxChars must be > 0");
        }
        if (timeout == null || timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be > 0");
        }
    }
}
