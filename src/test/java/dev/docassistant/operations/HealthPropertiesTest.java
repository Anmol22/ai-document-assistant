package dev.docassistant.operations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class HealthPropertiesTest {

    @Test
    void bindingNothingGivesTheDocumentedDefaults() {
        HealthProperties properties = bind(Map.of());

        assertThat(properties.cacheTtl()).isEqualTo(Duration.ofSeconds(10));
        assertThat(properties.probeTimeout()).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void environmentStyleValuesAreBound() {
        HealthProperties properties = bind(Map.of("health.cache-ttl", "1s", "health.probe-timeout", "100ms"));

        assertThat(properties.cacheTtl()).isEqualTo(Duration.ofSeconds(1));
        assertThat(properties.probeTimeout()).isEqualTo(Duration.ofMillis(100));
    }

    @Test
    void aCacheWindowBelowOneSecondFailsNamingTheSetting() {
        assertThatThrownBy(() -> new HealthProperties(Duration.ofMillis(999), Duration.ofSeconds(2)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("health.cache-ttl")
                .hasMessageContaining("HEALTH_CACHE_TTL");
        assertThatThrownBy(() -> bind(Map.of("health.cache-ttl", "0s")))
                .rootCause()
                .hasMessageContaining("HEALTH_CACHE_TTL");
    }

    @Test
    void aProbeTimeoutBelowOneHundredMillisecondsFailsNamingTheSetting() {
        assertThatThrownBy(() -> new HealthProperties(Duration.ofSeconds(10), Duration.ofMillis(99)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("health.probe-timeout")
                .hasMessageContaining("HEALTH_PROBE_TIMEOUT");
        assertThatThrownBy(() -> new HealthProperties(Duration.ofSeconds(10), Duration.ofSeconds(-1)))
                .hasMessageContaining("HEALTH_PROBE_TIMEOUT");
    }

    @Test
    void aNullValueFailsLikeATooSmallOne() {
        assertThatThrownBy(() -> new HealthProperties(null, Duration.ofSeconds(2)))
                .hasMessageContaining("HEALTH_CACHE_TTL");
        assertThatThrownBy(() -> new HealthProperties(Duration.ofSeconds(10), null))
                .hasMessageContaining("HEALTH_PROBE_TIMEOUT");
    }

    @Test
    void aValueThatIsNotADurationFailsToBind() {
        assertThatThrownBy(() -> bind(Map.of("health.cache-ttl", "soon"))).hasMessageContaining("health");
    }

    private static HealthProperties bind(Map<String, String> source) {
        return new Binder(new MapConfigurationPropertySource(source)).bindOrCreate("health", HealthProperties.class);
    }
}
