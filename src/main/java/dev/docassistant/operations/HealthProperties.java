package dev.docassistant.operations;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Health endpoint settings (entities.md: AppConfig). A bad value fails startup with an error that names the
 * setting.
 *
 * @param cacheTtl how long the LM Studio result is reused before the next probe (at least 1 s)
 * @param probeTimeout the time limit of each of the two probes (at least 100 ms)
 */
@ConfigurationProperties("health")
public record HealthProperties(
        @DefaultValue("10s") Duration cacheTtl,
        @DefaultValue("2s") Duration probeTimeout) {

    public static final Duration MIN_CACHE_TTL = Duration.ofSeconds(1);
    public static final Duration MIN_PROBE_TIMEOUT = Duration.ofMillis(100);

    public HealthProperties {
        if (cacheTtl == null || cacheTtl.compareTo(MIN_CACHE_TTL) < 0) {
            throw new IllegalArgumentException("health.cache-ttl (HEALTH_CACHE_TTL) must be at least 1s");
        }
        if (probeTimeout == null || probeTimeout.compareTo(MIN_PROBE_TIMEOUT) < 0) {
            throw new IllegalArgumentException("health.probe-timeout (HEALTH_PROBE_TIMEOUT) must be at least 100ms");
        }
    }
}
