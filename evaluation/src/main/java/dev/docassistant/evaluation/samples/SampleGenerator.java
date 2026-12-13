package dev.docassistant.evaluation.samples;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdfwriter.compress.CompressParameters;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

/**
 * Writes the sample PDFs from the authored text, the same bytes every time (NFR12.21): one page per text block, a fixed
 * font and size, a fixed document ID, no dates and no compression, so no clock and no zlib version can change a byte.
 * Started by hand, never by a run.
 */
public final class SampleGenerator {

    /** A line of exactly this text separates two pages in an authored text file. */
    public static final String PAGE_SEPARATOR = "=====";

    private static final float FONT_SIZE = 12f;
    private static final float LEADING = 15f;
    private static final float MARGIN = 72f;
    /** A fixed 16-byte identifier: the trailer ID would otherwise be derived from the clock. */
    private static final byte[] FIXED_ID = "doc-assistant-01".getBytes(StandardCharsets.US_ASCII);

    private SampleGenerator() {}

    /** Splits authored text into one block per page. */
    public static List<String> pageBlocks(String authoredText) {
        List<String> blocks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : authoredText.replace("\r\n", "\n").split("\n", -1)) {
            if (line.strip().equals(PAGE_SEPARATOR)) {
                blocks.add(current.toString().strip());
                current.setLength(0);
            } else {
                current.append(line).append('\n');
            }
        }
        blocks.add(current.toString().strip());
        return blocks;
    }

    /** Writes one PDF: one page per block of the authored text. */
    public static byte[] generate(String authoredText) {
        List<String> blocks = pageBlocks(authoredText);
        try (PDDocument document = new PDDocument()) {
            PDFont font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDRectangle size = PDRectangle.A4;
            float maxWidth = size.getWidth() - 2 * MARGIN;
            for (int i = 0; i < blocks.size(); i++) {
                PDPage page = new PDPage(size);
                document.addPage(page);
                writePage(document, page, font, blocks.get(i), maxWidth, size.getHeight() - MARGIN, i + 1);
            }
            COSArray id = new COSArray();
            id.add(new COSString(FIXED_ID));
            id.add(new COSString(FIXED_ID));
            document.getDocument().getTrailer().setItem(COSName.ID, id);

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out, CompressParameters.NO_COMPRESSION);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("the sample PDF could not be written", e);
        }
    }

    private static void writePage(
            PDDocument document, PDPage page, PDFont font, String block, float maxWidth, float top, int pageNumber)
            throws IOException {
        try (PDPageContentStream content =
                new PDPageContentStream(document, page, PDPageContentStream.AppendMode.OVERWRITE, false)) {
            content.beginText();
            content.setFont(font, FONT_SIZE);
            content.setLeading(LEADING);
            content.newLineAtOffset(MARGIN, top);
            float y = top;
            boolean firstParagraph = true;
            for (String paragraph : block.split("\\n\\s*\\n")) {
                if (!firstParagraph) {
                    content.newLine();
                    y -= LEADING;
                }
                firstParagraph = false;
                for (String line : wrap(paragraph.replaceAll("\\s+", " ").strip(), font, maxWidth)) {
                    if (y - LEADING < MARGIN) {
                        throw new IllegalStateException("page " + pageNumber + " of the authored text is too long");
                    }
                    content.showText(line);
                    content.newLine();
                    y -= LEADING;
                }
            }
            content.endText();
        }
    }

    private static List<String> wrap(String paragraph, PDFont font, float maxWidth) throws IOException {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : paragraph.split(" ")) {
            String candidate = line.length() == 0 ? word : line + " " + word;
            if (line.length() > 0 && width(font, candidate) > maxWidth) {
                lines.add(line.toString());
                line = new StringBuilder(word);
            } else {
                line = new StringBuilder(candidate);
            }
        }
        if (line.length() > 0) {
            lines.add(line.toString());
        }
        return lines;
    }

    private static float width(PDFont font, String text) throws IOException {
        try {
            return font.getStringWidth(text) / 1000f * FONT_SIZE;
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("the authored text holds a character the sample font cannot write", e);
        }
    }

    /** Writes a PDF next to every {@code *.txt} file of the folder, with the same base name. */
    public static List<Path> generateAll(Path folder) throws IOException {
        List<Path> written = new ArrayList<>();
        List<Path> sources;
        try (Stream<Path> files = Files.list(folder)) {
            sources = files.filter(p -> p.getFileName().toString().endsWith(".txt"))
                    .sorted()
                    .toList();
        }
        for (Path source : sources) {
            String name = source.getFileName().toString();
            Path target = folder.resolve(name.substring(0, name.length() - ".txt".length()) + ".pdf");
            Files.write(target, generate(Files.readString(source, StandardCharsets.UTF_8)));
            written.add(target);
        }
        return written;
    }

    /** Usage: {@code SampleGenerator <folder holding the authored .txt files>}. */
    public static void main(String[] args) throws IOException {
        if (args.length != 1) {
            throw new IllegalArgumentException("usage: SampleGenerator <folder with the authored .txt files>");
        }
        for (Path path : generateAll(Path.of(args[0]))) {
            System.out.println("wrote " + path);
        }
    }
}
