package dev.docassistant.operations;

/**
 * A probe that has been started, or whose answer is already known. Both probes are started first and awaited
 * second, so the two run at the same time and the worst case is the slower of them, not their sum (u4
 * performance-design section 2).
 */
@FunctionalInterface
interface PendingStatus {

    /** Waits for the answer, never longer than the probe's own limit, and never throws. */
    ComponentStatus await();

    static PendingStatus of(ComponentStatus status) {
        return () -> status;
    }
}
