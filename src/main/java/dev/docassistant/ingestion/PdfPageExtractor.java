package dev.docassistant.ingestion;

import java.awt.Rectangle;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.reader.ExtractedTextFormatter;
import org.springframework.ai.reader.pdf.layout.PDFLayoutTextStripperByArea;
import org.springframework.util.StringUtils;

/**
 * Extracts text page by page, with the hostile-PDF limits of ADR-0006.
 *
 * <ul>
 *   <li>PDFBox opens the server-named temporary file with {@link Loader#loadPDF(java.io.File)}, a buffered
 *       random-access reader, instead of loading the bytes whole. The path comes from {@code UploadStore} and is
 *       derived from the document ID, never from the uploaded file name (security-design §5).
 *   <li>Each page's text comes from Spring AI's {@link PDFLayoutTextStripperByArea} over the page's media box
 *       with the same {@link ExtractedTextFormatter} as Spring AI's page reader ({@code handleSinglePage}), so the
 *       text is the same as u1's.
 *   <li>The page count is checked against {@code maxPages} before any text is extracted. Before <em>every</em>
 *       page, the cancellation check and the deadline are checked, including pages without text (NFR-design
 *       review Major 1). After every page, the running character total is checked.
 *   <li>Page {@code i} (0-based) is page number {@code i + 1} (BR2.1). A page without text yields no {@link
 *       PageText}, but it still counts towards {@link Extraction#pageCount()}.
 * </ul>
 */
public final class PdfPageExtractor {

    private static final Logger LOG = LoggerFactory.getLogger(PdfPageExtractor.class);

    private static final String REGION = "pdfPageRegion";
    private static final Pattern HORIZONTAL_SPACE = Pattern.compile("[ \\t\\x0B\\f]+");
    private static final Pattern BLANK_LINES = Pattern.compile("\\n{3,}");

    /** u1's formatter: no lines removed. */
    private static final ExtractedTextFormatter FORMATTER = ExtractedTextFormatter.builder()
            .withNumberOfTopTextLinesToDelete(0)
            .withNumberOfBottomTextLinesToDelete(0)
            .build();

    /** The physical page count and the pages that carry text, in physical order. */
    public record Extraction(int pageCount, List<PageText> pages) {

        public Extraction {
            pages = List.copyOf(pages);
        }
    }

    /** The file could not be parsed as a PDF (corrupt, truncated, encrypted). Carries no content. */
    public static final class UnreadablePdfException extends RuntimeException {

        UnreadablePdfException(Throwable cause) {
            super("The file could not be read as a PDF", cause);
        }
    }

    /**
     * Extracts every page's text.
     *
     * @param pdf the temporary file of one upload
     * @param limits the page, character and time limits
     * @param stillWanted asked before every page; {@code false} stops with {@link ExtractionCancelledException}
     * @param deadline extraction must finish before it; checked before every page
     * @throws UnreadablePdfException when the file cannot be parsed
     * @throws ExtractionLimitException when a limit is hit
     * @throws ExtractionCancelledException when {@code stillWanted} says no
     */
    public Extraction extract(Path pdf, ExtractionLimits limits, BooleanSupplier stillWanted, Instant deadline) {
        Objects.requireNonNull(limits, "limits");
        Objects.requireNonNull(stillWanted, "stillWanted");
        Objects.requireNonNull(deadline, "deadline");
        PDDocument document = load(pdf);
        try {
            return extractPages(document, limits, stillWanted, deadline);
        } catch (ExtractionLimitException | ExtractionCancelledException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new UnreadablePdfException(e);
        } finally {
            close(document);
        }
    }

    private static PDDocument load(Path pdf) {
        if (pdf == null) {
            throw new UnreadablePdfException(null);
        }
        try {
            return Loader.loadPDF(pdf.toFile());
        } catch (IOException | RuntimeException e) {
            throw new UnreadablePdfException(e);
        }
    }

    private static Extraction extractPages(
            PDDocument document, ExtractionLimits limits, BooleanSupplier stillWanted, Instant deadline)
            throws IOException {
        int pageCount = document.getNumberOfPages();
        if (pageCount > limits.maxPages()) {
            throw new ExtractionLimitException(ExtractionLimitException.Limit.PAGES);
        }
        PDFLayoutTextStripperByArea stripper = new PDFLayoutTextStripperByArea();
        List<PageText> pages = new ArrayList<>();
        long totalChars = 0;
        int pageNumber = 0;
        for (PDPage page : document.getPages()) {
            pageNumber++;
            if (!stillWanted.getAsBoolean()) {
                throw new ExtractionCancelledException();
            }
            if (!Instant.now().isBefore(deadline)) {
                throw new ExtractionLimitException(ExtractionLimitException.Limit.TIME);
            }
            String text = pageText(stripper, page, pageNumber);
            totalChars += text.length();
            if (totalChars > limits.maxChars()) {
                throw new ExtractionLimitException(ExtractionLimitException.Limit.CHARACTERS);
            }
            if (!text.isEmpty()) {
                pages.add(new PageText(pageNumber, text));
            }
        }
        return new Extraction(pageCount, pages);
    }

    /** As Spring AI's {@code PagePdfDocumentReader.handleSinglePage} with no top or bottom margin, then normalised. */
    private static String pageText(PDFLayoutTextStripperByArea stripper, PDPage page, int pageNumber)
            throws IOException {
        PDRectangle box = page.getMediaBox();
        int x0 = (int) box.getLowerLeftX();
        int width = (int) box.getWidth();
        int y0 = (int) box.getLowerLeftY();
        int height = (int) box.getHeight();
        stripper.addRegion(REGION, new Rectangle(x0, y0, width, height));
        try {
            stripper.extractRegions(page);
            String raw = stripper.getTextForRegion(REGION);
            if (!StringUtils.hasText(raw)) {
                return "";
            }
            return normalise(FORMATTER.format(raw, pageNumber));
        } finally {
            stripper.removeRegion(REGION);
        }
    }

    /** Collapses the layout stripper's padding: single spaces, trimmed lines, at most one blank line. */
    static String normalise(String text) {
        if (text == null) {
            return "";
        }
        String[] lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            sb.append(HORIZONTAL_SPACE.matcher(line).replaceAll(" ").strip()).append('\n');
        }
        return BLANK_LINES.matcher(sb.toString()).replaceAll("\n\n").strip();
    }

    private static void close(PDDocument document) {
        try {
            document.close();
        } catch (IOException e) {
            // Closing a read-only document cannot lose data; record the class name and carry on.
            LOG.debug("pdf.close.failed error={}", e.getClass().getSimpleName());
        }
    }
}
