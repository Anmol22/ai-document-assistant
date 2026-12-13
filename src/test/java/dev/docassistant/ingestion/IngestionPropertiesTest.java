package dev.docassistant.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.util.unit.DataSize;

class IngestionPropertiesTest {

    @Test
    void bindingNothingGivesTheDocumentedDefaults() {
        IngestionProperties properties = bind(Map.of());

        assertThat(properties.chunkSize()).isEqualTo(1000);
        assertThat(properties.chunkOverlap()).isEqualTo(150);
        assertThat(properties.concurrency()).isEqualTo(1);
        assertThat(properties.maxUploadSize()).isEqualTo(DataSize.ofMegabytes(50));
        assertThat(properties.uploadTempDir())
                .isEqualTo(Path.of(System.getProperty("java.io.tmpdir"), "docassistant-uploads")
                        .toAbsolutePath()
                        .normalize());
        assertThat(properties.maxPages()).isEqualTo(2000);
        assertThat(properties.maxExtractedChars()).isEqualTo(20_000_000L);
        assertThat(properties.extractionTimeout()).isEqualTo(Duration.ofMinutes(5));
        assertThat(properties.extractionLimits())
                .isEqualTo(new ExtractionLimits(2000, 20_000_000L, Duration.ofMinutes(5)));
    }

    @Test
    void environmentStyleValuesAreBound(@org.junit.jupiter.api.io.TempDir Path dir) {
        IngestionProperties properties = bind(Map.of(
                "ingestion.max-upload-size", "1MB",
                "ingestion.upload-temp-dir", dir.toString(),
                "ingestion.concurrency", "2",
                "ingestion.max-pages", "3",
                "ingestion.max-extracted-chars", "500",
                "ingestion.extraction-timeout", "200ms"));

        assertThat(properties.maxUploadSize().toBytes()).isEqualTo(1024 * 1024);
        assertThat(properties.uploadTempDir()).isEqualTo(dir.toAbsolutePath().normalize());
        assertThat(properties.concurrency()).isEqualTo(2);
        assertThat(properties.extractionLimits()).isEqualTo(new ExtractionLimits(3, 500, Duration.ofMillis(200)));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 3, -1})
    void concurrencyOutsideOneToTwoFailsNamingTheSetting(int concurrency) {
        assertThatThrownBy(() -> properties(concurrency, DataSize.ofMegabytes(50), 2000, 1000, Duration.ofMinutes(5)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ingestion.concurrency")
                .hasMessageContaining("INGESTION_CONCURRENCY");
    }

    @Test
    void nonPositiveLimitsFailNamingTheSetting() {
        assertThatThrownBy(() -> properties(1, DataSize.ofBytes(0), 2000, 1000, Duration.ofMinutes(5)))
                .hasMessageContaining("ingestion.max-upload-size");
        assertThatThrownBy(() -> properties(1, DataSize.ofMegabytes(1), 0, 1000, Duration.ofMinutes(5)))
                .hasMessageContaining("ingestion.max-pages");
        assertThatThrownBy(() -> properties(1, DataSize.ofMegabytes(1), 10, 0, Duration.ofMinutes(5)))
                .hasMessageContaining("ingestion.max-extracted-chars");
        assertThatThrownBy(() -> properties(1, DataSize.ofMegabytes(1), 10, 10, Duration.ZERO))
                .hasMessageContaining("ingestion.extraction-timeout");
        assertThatThrownBy(() -> properties(1, DataSize.ofMegabytes(1), 10, 10, Duration.ofSeconds(-1)))
                .hasMessageContaining("ingestion.extraction-timeout");
    }

    @Test
    void anOverlapNotSmallerThanTheChunkSizeStillFails() {
        assertThatThrownBy(() -> new IngestionProperties(
                        100, 100, 1, DataSize.ofMegabytes(1), null, 10, 10, Duration.ofSeconds(1)))
                .hasMessageContaining("ingestion.chunk-overlap");
    }

    @Test
    void extractionLimitsRejectNonPositiveValues() {
        assertThatThrownBy(() -> new ExtractionLimits(0, 1, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExtractionLimits(1, 0, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExtractionLimits(1, 1, null)).isInstanceOf(IllegalArgumentException.class);
    }

    private static IngestionProperties properties(
            int concurrency, DataSize maxUpload, int maxPages, long maxChars, Duration timeout) {
        return new IngestionProperties(1000, 150, concurrency, maxUpload, null, maxPages, maxChars, timeout);
    }

    private static IngestionProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate("ingestion", IngestionProperties.class);
    }
}
