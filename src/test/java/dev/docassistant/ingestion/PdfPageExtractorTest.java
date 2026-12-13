package dev.docassistant.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.docassistant.fixtures.SamplePdfGenerator;
import dev.docassistant.fixtures.TestPdfs;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Test-first cases for physical page numbering (BR2.1), written before {@link PdfPageExtractor} existed. u3 moved
 * the extractor onto a temporary file with limits; the u1 expectations below are unchanged, and the u3 limit and
 * cancellation cases follow them.
 */
class PdfPageExtractorTest {

    private static final ExtractionLimits GENEROUS = new ExtractionLimits(2000, 20_000_000, Duration.ofMinutes(5));

    private final PdfPageExtractor extractor = new PdfPageExtractor();

    @TempDir
    Path dir;

    // --- u1 page numbering (expectations unchanged) ------------------------------------------------------------

    @Test
    void threePagePdfGivesPagesOneTwoThreeInPhysicalOrder() {
        byte[] pdf = TestPdfs.pdf(List.of(
                "Alpha text lives on the first page.",
                "Bravo text lives on the second page.",
                "Charlie text lives on the third page."));

        PdfPageExtractor.Extraction extraction = extract(pdf);

        assertThat(extraction.pageCount()).isEqualTo(3);
        assertThat(extraction.pages()).extracting(PageText::pageNumber).containsExactly(1, 2, 3);
        assertThat(extraction.pages().get(0).text()).contains("Alpha").doesNotContain("Bravo", "Charlie");
        assertThat(extraction.pages().get(1).text()).contains("Bravo").doesNotContain("Alpha", "Charlie");
        assertThat(extraction.pages().get(2).text()).contains("Charlie").doesNotContain("Alpha", "Bravo");
    }

    @Test
    void pageWithoutTextYieldsNoPageTextButKeepsPhysicalNumbering() {
        byte[] pdf = TestPdfs.pdf(Arrays.asList("Text on page one.", null, "Text on page three."));

        PdfPageExtractor.Extraction extraction = extract(pdf);

        assertThat(extraction.pageCount()).isEqualTo(3);
        assertThat(extraction.pages()).extracting(PageText::pageNumber).containsExactly(1, 3);
        assertThat(extraction.pages().get(1).text()).contains("page three");
    }

    @Test
    void pdfWithNoTextAtAllYieldsNoPages() {
        byte[] pdf = TestPdfs.pdf(Arrays.asList(null, null));

        PdfPageExtractor.Extraction extraction = extract(pdf);

        assertThat(extraction.pageCount()).isEqualTo(2);
        assertThat(extraction.pages()).isEmpty();
    }

    @Test
    void multiLinePageTextKeepsItsLinesAndDropsLayoutPadding() {
        byte[] pdf = TestPdfs.pdf(List.of("First line of text.\nSecond line of text."));

        PdfPageExtractor.Extraction extraction = extract(pdf);

        String text = extraction.pages().get(0).text();
        assertThat(text).contains("First line of text.").contains("Second line of text.");
        assertThat(text).doesNotContain("  ").doesNotStartWith(" ");
    }

    @Test
    void bytesThatAreNotAPdfAreRejectedAsUnreadable() {
        byte[] notPdf = "this is plain text, not a PDF".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> extract(notPdf)).isInstanceOf(PdfPageExtractor.UnreadablePdfException.class);
    }

    @Test
    void emptyBytesAreRejectedAsUnreadable() {
        assertThatThrownBy(() -> extract(new byte[0])).isInstanceOf(PdfPageExtractor.UnreadablePdfException.class);
    }

    // --- u3 limits and cancellation (ADR-0006) -----------------------------------------------------------------

    @Test
    void tooManyPagesFailsBeforeAnyPageIsRead() {
        Path pdf = write(TestPdfs.pdf(List.of("one", "two", "three", "four")));
        AtomicInteger checks = new AtomicInteger();

        assertThatThrownBy(() -> extractor.extract(
                        pdf, new ExtractionLimits(3, 1_000_000, Duration.ofMinutes(1)), counting(checks), later()))
                .isInstanceOfSatisfying(
                        ExtractionLimitException.class,
                        e -> assertThat(e.limit()).isEqualTo(ExtractionLimitException.Limit.PAGES));
        assertThat(checks).hasValue(0);
    }

    @Test
    void theRunningCharacterTotalIsCapped() {
        Path pdf = write(SamplePdfGenerator.textHeavy(2_000));

        assertThatThrownBy(() -> extractor.extract(
                        pdf, new ExtractionLimits(10, 500, Duration.ofMinutes(1)), () -> true, later()))
                .isInstanceOfSatisfying(
                        ExtractionLimitException.class,
                        e -> assertThat(e.limit()).isEqualTo(ExtractionLimitException.Limit.CHARACTERS));
    }

    @Test
    void aPassedDeadlineStopsBeforeTheFirstPage() {
        Path pdf = write(TestPdfs.pdf(List.of("one", "two")));

        assertThatThrownBy(() -> extractor.extract(
                        pdf, GENEROUS, () -> true, Instant.now().minusSeconds(1)))
                .isInstanceOfSatisfying(
                        ExtractionLimitException.class,
                        e -> assertThat(e.limit()).isEqualTo(ExtractionLimitException.Limit.TIME));
    }

    /** NFR-design review Major 1: blank (scanned) pages are checked too. */
    @Test
    void cancellationIsCheckedBeforeEveryPageIncludingBlankOnes() {
        Path pdf = write(SamplePdfGenerator.blankPages(50));
        AtomicInteger checks = new AtomicInteger();
        BooleanSupplier wantedForTenPages = () -> checks.incrementAndGet() <= 10;

        assertThatThrownBy(() -> extractor.extract(pdf, GENEROUS, wantedForTenPages, later()))
                .isInstanceOf(ExtractionCancelledException.class);
        assertThat(checks).hasValue(11);
    }

    @Test
    void anEncryptedPdfIsUnreadable() {
        Path pdf = write(SamplePdfGenerator.encrypted());

        assertThatThrownBy(() -> extractor.extract(pdf, GENEROUS, () -> true, later()))
                .isInstanceOf(PdfPageExtractor.UnreadablePdfException.class)
                .hasMessage("The file could not be read as a PDF");
    }

    @Test
    void aTruncatedPdfIsUnreadable() {
        Path pdf = write(SamplePdfGenerator.truncated());

        assertThatThrownBy(() -> extractor.extract(pdf, GENEROUS, () -> true, later()))
                .isInstanceOf(PdfPageExtractor.UnreadablePdfException.class);
    }

    @Test
    void aMissingFileIsUnreadable() {
        assertThatThrownBy(() -> extractor.extract(dir.resolve("absent.pdf"), GENEROUS, () -> true, later()))
                .isInstanceOf(PdfPageExtractor.UnreadablePdfException.class);
    }

    @Test
    void theLimitExceptionNamesTheLimitWithAConstant() {
        assertThat(new ExtractionLimitException(ExtractionLimitException.Limit.CHARACTERS))
                .hasMessage("PDF extraction limit reached: characters");
        assertThat(ExtractionLimitException.Limit.TIME.logValue()).isEqualTo("time");
    }

    private PdfPageExtractor.Extraction extract(byte[] pdf) {
        return extractor.extract(write(pdf), GENEROUS, () -> true, later());
    }

    private Path write(byte[] bytes) {
        try {
            return Files.write(dir.resolve(UUID.randomUUID() + ".pdf"), bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static BooleanSupplier counting(AtomicInteger checks) {
        return () -> {
            checks.incrementAndGet();
            return true;
        };
    }

    private static Instant later() {
        return Instant.now().plus(Duration.ofMinutes(1));
    }
}
