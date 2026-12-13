package dev.docassistant.startup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.docassistant.gateway.ModelGatewayProperties;
import dev.docassistant.gateway.ModelUnavailableException;
import dev.docassistant.index.KnowledgeIndex;
import dev.docassistant.ingestion.IngestionProperties;
import dev.docassistant.support.FakeModelGateway;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.util.unit.DataSize;

@ExtendWith(OutputCaptureExtension.class)
class StartupChecksTest {

    private final FakeModelGateway gateway = new FakeModelGateway();
    private final KnowledgeIndex index = mock(KnowledgeIndex.class);

    @Test
    void passesWhenDimensionsAndModelsMatch() {
        when(index.columnDimension()).thenReturn(768);
        when(index.storedEmbeddingModels()).thenReturn(Set.of(FakeModelGateway.MODEL_NAME));

        assertThatCode(() -> checks(768).run(null)).doesNotThrowAnyException();
    }

    @Test
    void passesOnAnEmptyIndex() {
        when(index.columnDimension()).thenReturn(768);
        when(index.storedEmbeddingModels()).thenReturn(Set.of());

        assertThatCode(() -> checks(768).run(null)).doesNotThrowAnyException();
    }

    @Test
    void probeDimensionMismatchFailsNamingBothSizes() {
        gateway.dimension(1024);
        when(index.columnDimension()).thenReturn(768);

        assertThatThrownBy(() -> checks(768).run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("1024")
                .hasMessageContaining("vector(768)")
                .hasMessageContaining("re-embedding");
    }

    @Test
    void configuredDimensionMismatchFailsNamingBothSizes() {
        when(index.columnDimension()).thenReturn(768);

        assertThatThrownBy(() -> checks(384).run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("384")
                .hasMessageContaining("vector(768)");
    }

    @Test
    void storedChunksFromAnotherModelFailNamingBothModels() {
        when(index.columnDimension()).thenReturn(768);
        when(index.storedEmbeddingModels()).thenReturn(Set.of(FakeModelGateway.MODEL_NAME, "bge-base-en-v1.5"));

        assertThatThrownBy(() -> checks(768).run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(FakeModelGateway.MODEL_NAME)
                .hasMessageContaining("bge-base-en-v1.5")
                .hasMessageContaining("re-embedding");
    }

    @Test
    void unreachableEmbeddingModelStopsStartup() {
        when(index.columnDimension()).thenReturn(768);
        FakeModelGateway down = new FakeModelGateway() {
            @Override
            public int probeEmbeddingDimension() {
                throw new ModelUnavailableException("down", null);
            }
        };

        assertThatThrownBy(() -> new StartupChecks(down, index, properties(768), ingestion(1)).run(null))
                .isInstanceOf(ModelUnavailableException.class);
    }

    @Test
    void twoIngestionWorkersLogTheMemoryWarningOnce(CapturedOutput output) {
        when(index.columnDimension()).thenReturn(768);
        when(index.storedEmbeddingModels()).thenReturn(Set.of());

        new StartupChecks(gateway, index, properties(768), ingestion(2)).run(null);

        assertThat(output.getAll()).containsOnlyOnce(StartupChecks.CONCURRENCY_TWO_WARNING);
    }

    @Test
    void oneIngestionWorkerLogsNoMemoryWarning(CapturedOutput output) {
        when(index.columnDimension()).thenReturn(768);
        when(index.storedEmbeddingModels()).thenReturn(Set.of());

        checks(768).run(null);

        assertThat(output.getAll()).doesNotContain(StartupChecks.CONCURRENCY_TWO_WARNING);
    }

    private StartupChecks checks(int configuredDimension) {
        return new StartupChecks(gateway, index, properties(configuredDimension), ingestion(1));
    }

    private static IngestionProperties ingestion(int concurrency) {
        return new IngestionProperties(
                1000, 150, concurrency, DataSize.ofMegabytes(50), null, 2000, 20_000_000, Duration.ofMinutes(5));
    }

    private static ModelGatewayProperties properties(int dimension) {
        return new ModelGatewayProperties(
                "http://localhost:1234/v1",
                "http://localhost:1234/v1",
                "qwen2.5-7b-instruct",
                FakeModelGateway.MODEL_NAME,
                dimension,
                List.of("localhost"),
                Duration.ofSeconds(5),
                Duration.ofSeconds(30),
                Duration.ofSeconds(60),
                2,
                Duration.ofMillis(200),
                Duration.ofMillis(400),
                32,
                Duration.ofSeconds(10),
                Duration.ofSeconds(20));
    }
}
