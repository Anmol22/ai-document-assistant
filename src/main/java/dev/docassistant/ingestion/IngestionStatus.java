package dev.docassistant.ingestion;

/**
 * A snapshot of the ingestion queue, for u4's health check (contract C3 addition, ADR-0006).
 *
 * @param queued document IDs waiting for a worker
 * @param active workers currently running a document
 * @param abandoned extraction threads that ignored the watchdog and are still alive (at most one per worker)
 * @param stuck true while an abandoned thread has outlived a further {@code extraction-timeout}; ingestion is then
 *     degraded until that thread exits or the service restarts
 */
public record IngestionStatus(int queued, int active, int abandoned, boolean stuck) {}
