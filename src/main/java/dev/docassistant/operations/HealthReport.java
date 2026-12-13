package dev.docassistant.operations;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The public health answer in the shape of contract C1: {@code {"status":"UP","components":{"db":{"status":
 * "UP"},"lmStudio":{"status":"UP"}}}}. Statuses only (BR18.2): the controller copies just these values into this
 * record, so nothing else can leak through health by accident.
 */
public record HealthReport(HealthStatus status, Map<String, Component> components) {

    /** One component's status; nothing else about it is ever exposed. */
    public record Component(ComponentStatus status) {}

    static HealthReport of(ComponentStatus db, ComponentStatus lmStudio) {
        Map<String, Component> components = new LinkedHashMap<>();
        components.put("db", new Component(db));
        components.put("lmStudio", new Component(lmStudio));
        return new HealthReport(
                HealthStatusAggregator.aggregate(db, lmStudio), java.util.Collections.unmodifiableMap(components));
    }
}
