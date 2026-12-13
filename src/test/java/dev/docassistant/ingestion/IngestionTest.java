package dev.docassistant.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.docassistant.fixtures.SamplePdfGenerator;
import dev.docassistant.fixtures.TestPdfs;
import dev.docassistant.gateway.ModelUnavailableException;
import dev.docassistant.gateway.RetryProfile;
import dev.docassistant.index.ChunkToStore;
import dev.docassistant.support.FakeModelGateway;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The pipeline with the real extractor and chunker and the fake gateway (BR13.4-BR13.7, BR15.4). */
class IngestionTest {

    private static final ExtractionLimits GENEROUS = new ExtractionLimits(2000, 20_000_000, Duration.ofMinutes(5));
    private static final UUID ID = UUID.randomUUID();

    private final FakeModelGateway gateway = new FakeModelGateway();

    @TempDir
    Path dir;

    @Test
    void seventyChunksAreEmbeddedInThreeIngestionBatchesAndKeepTheirPages() {
        Path pdf = write(TestPdfs.pdf(pages(70)));

        IngestionResult result = ingestion(GENEROUS).process(ID, pdf, "seventy.pdf", () -> true, later());

        assertThat(result).isInstanceOfSatisfying(IngestionResult.Ready.class, ready -> {
            assertThat(ready.pageCount()).isEqualTo(70);
            assertThat(ready.chunks()).hasSize(70);
            assertThat(ready.chunks())
                    .extracting(ChunkToStore::page)
                    .startsWith(1, 2, 3)
                    .endsWith(70);
            assertThat(ready.chunks()).extracting(ChunkToStore::fileName).containsOnly("seventy.pdf");
            assertThat(ready.chunks())
                    .extracting(ChunkToStore::embeddingModel)
                    .containsOnly(FakeModelGateway.MODEL_NAME);
        });
        assertThat(gateway.embedCalls()).isEqualTo(3);
        assertThat(gateway.embedInputs()).extracting(List::size).containsExactly(32, 32, 6);
        assertThat(gateway.embedProfiles()).containsOnly(RetryProfile.INGESTION);
    }

    @Test
    void aDocumentThatStopsBeingWantedStopsBeforeTheNextBatch() {
        Path pdf = write(TestPdfs.pdf(pages(70)));

        IngestionResult result = ingestion(GENEROUS).process(ID, pdf, "a.pdf", () -> gateway.embedCalls() < 1, later());

        assertThat(result).isEqualTo(new IngestionResult.Cancelled(IngestionResult.Phase.EMBEDDING));
        assertThat(gateway.embedCalls()).isEqualTo(1);
    }

    @Test
    void aDocumentThatStopsBeingWantedDuringExtractionIsCancelledWithoutAnyEmbedding() {
        Path pdf = write(TestPdfs.pdf(pages(5)));

        IngestionResult result = ingestion(GENEROUS).process(ID, pdf, "a.pdf", () -> false, later());

        assertThat(result).isEqualTo(new IngestionResult.Cancelled(IngestionResult.Phase.EXTRACTING));
        assertThat(gateway.embedCalls()).isZero();
    }

    @Test
    void aModelFailureIsEmbeddingUnavailable() {
        Path pdf = write(TestPdfs.pdf(pages(3)));
        gateway.failEveryCallWith(
                () -> new ModelUnavailableException(ModelUnavailableException.Kind.HTTP_STATUS, "503", null));

        IngestionResult result = ingestion(GENEROUS).process(ID, pdf, "a.pdf", () -> true, later());

        assertThat(result).isEqualTo(new IngestionResult.Failed(IngestionResult.Reason.EMBEDDING_UNAVAILABLE));
        assertThat(gateway.embedCalls()).isEqualTo(1);
    }

    @Test
    void blankPagesOnlyGiveNoExtractableText() {
        Path pdf = write(SamplePdfGenerator.blankPages(4));

        IngestionResult result = ingestion(GENEROUS).process(ID, pdf, "scan.pdf", () -> true, later());

        assertThat(result).isEqualTo(new IngestionResult.Failed(IngestionResult.Reason.NO_EXTRACTABLE_TEXT));
        assertThat(gateway.embedCalls()).isZero();
    }

    @Test
    void eachLimitIsUnreadablePdfNamingTheLimit() {
        Path fourPages = write(TestPdfs.pdf(pages(4)));
        Path heavy = write(SamplePdfGenerator.textHeavy(2_000));

        assertThat(ingestion(new ExtractionLimits(3, 1_000_000, Duration.ofMinutes(1)))
                        .process(ID, fourPages, "a.pdf", () -> true, later()))
                .isEqualTo(new IngestionResult.Failed(
                        IngestionResult.Reason.UNREADABLE_PDF, ExtractionLimitException.Limit.PAGES));
        assertThat(ingestion(new ExtractionLimits(10, 500, Duration.ofMinutes(1)))
                        .process(ID, heavy, "a.pdf", () -> true, later()))
                .isEqualTo(new IngestionResult.Failed(
                        IngestionResult.Reason.UNREADABLE_PDF, ExtractionLimitException.Limit.CHARACTERS));
        assertThat(ingestion(GENEROUS)
                        .process(
                                ID,
                                fourPages,
                                "a.pdf",
                                () -> true,
                                Instant.now().minusSeconds(1)))
                .isEqualTo(new IngestionResult.Failed(
                        IngestionResult.Reason.UNREADABLE_PDF, ExtractionLimitException.Limit.TIME));
        assertThat(gateway.embedCalls()).isZero();
    }

    @Test
    void anUnreadableFileIsUnreadablePdfWithoutALimit() {
        Path notPdf = write("%PDF- but nothing else".getBytes(StandardCharsets.US_ASCII));

        IngestionResult result = ingestion(GENEROUS).process(ID, notPdf, "a.pdf", () -> true, later());

        assertThat(result).isEqualTo(new IngestionResult.Failed(IngestionResult.Reason.UNREADABLE_PDF));
        assertThat(((IngestionResult.Failed) result).limit()).isNull();
    }

    @Test
    void aVectorCountMismatchThrows() {
        Path pdf = write(TestPdfs.pdf(pages(2)));
        FakeModelGateway shortchanging = new FakeModelGateway() {
            @Override
            public List<float[]> embed(List<String> texts, RetryProfile profile) {
                return List.of();
            }
        };
        Ingestion ingestion =
                new Ingestion(new PdfPageExtractor(), new PageChunker(1000, 150), shortchanging, 32, GENEROUS);

        assertThatThrownBy(() -> ingestion.process(ID, pdf, "a.pdf", () -> true, later()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("0 vectors for 2 chunks");
    }

    @Test
    void resultsValidateTheirShape() {
        assertThatThrownBy(() -> new IngestionResult.Failed(
                        IngestionResult.Reason.NO_EXTRACTABLE_TEXT, ExtractionLimitException.Limit.PAGES))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Ingestion(new PdfPageExtractor(), new PageChunker(10, 1), gateway, 0, GENEROUS))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new IngestionResult.Ready(1, List.of()).toString()).isEqualTo("Ready[pageCount=1, chunks=0]");
        assertThat(IngestionResult.Phase.EMBEDDING.logValue()).isEqualTo("embedding");
    }

    private Ingestion ingestion(ExtractionLimits limits) {
        return new Ingestion(new PdfPageExtractor(), new PageChunker(1000, 150), gateway, 32, limits);
    }

    private static List<String> pages(int count) {
        List<String> pages = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            pages.add("Public sample page number " + i + " about the reading room.");
        }
        return pages;
    }

    private Path write(byte[] bytes) {
        try {
            return Files.write(dir.resolve(UUID.randomUUID() + ".pdf"), bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Instant later() {
        return Instant.now().plus(Duration.ofMinutes(1));
    }
}
