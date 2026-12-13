package dev.docassistant.operations;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Logs a change in a component's health once, by component name (BR18.5, NFR8.20). The first result of a
 * component is logged too; a health check that runs every few seconds with a steady status logs nothing.
 */
final class HealthTransitionLogger {

    private static final Logger LOG = LoggerFactory.getLogger(HealthTransitionLogger.class);

    private final Map<String, ComponentStatus> last = new ConcurrentHashMap<>();

    void observe(String component, ComponentStatus status) {
        ComponentStatus previous = last.put(component, status);
        if (previous != status) {
            LOG.info("health.changed component={} status={}", component, status);
        }
    }
}
