package dev.docassistant.operations;

/** The overall health (BR18.1): {@code UP}, {@code DEGRADED} (LM Studio down) or {@code DOWN} (database down). */
public enum HealthStatus {
    UP,
    DEGRADED,
    DOWN
}
