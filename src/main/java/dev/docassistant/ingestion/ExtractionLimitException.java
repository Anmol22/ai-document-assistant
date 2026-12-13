package dev.docassistant.ingestion;

import java.util.Locale;
import java.util.Objects;

/**
 * A PDF hit one of the extraction limits (ADR-0006). The document then fails {@code UNREADABLE_PDF}; the log
 * names the limit with a constant, never content.
 */
public final class ExtractionLimitException extends RuntimeException {

    /** Which limit was hit. */
    public enum Limit {
        PAGES,
        CHARACTERS,
        TIME;

        /** The value written to the {@code limit} log field: {@code pages}, {@code characters}, {@code time}. */
        public String logValue() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private final Limit limit;

    public ExtractionLimitException(Limit limit) {
        super("PDF extraction limit reached: "
                + Objects.requireNonNull(limit, "limit").logValue());
        this.limit = limit;
    }

    public Limit limit() {
        return limit;
    }
}
