package dev.docassistant.gateway;

import java.util.Locale;

/**
 * Which failures of an embedding call the gateway retries (u3 BR13.6; reliability-design §5; contract C5
 * amendment, ADR-0006). Both profiles use the same retry count and backoff ({@code gateway.max-retries},
 * {@code gateway.initial-backoff}, {@code gateway.max-backoff}). HTTP 429, other 4xx statuses, timeouts and
 * malformed replies are never retried by either.
 */
public enum RetryProfile {
    /** Ingestion batches: connection errors and HTTP 5xx are retried. */
    INGESTION,
    /** Question embeddings and the startup probe: connection errors only (u2 behaviour). */
    QUERY;

    /** The value written to the {@code profile} log field. */
    public String logValue() {
        return name().toLowerCase(Locale.ROOT);
    }
}
