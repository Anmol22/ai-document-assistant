package dev.docassistant.fixtures;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;

/**
 * Writes {@code samples/skeleton-sample.pdf}: three pages of project-authored public text about a
 * fictional project. Page 2 states the Aurora launch date, which the integration tests and the smoke
 * scripts ask about. The generated file is committed; re-run this class only to change the sample.
 *
 * <p>The u3 variants ({@link #blankPages}, {@link #textHeavy}, {@link #encrypted}, {@link #truncated}) are built
 * in memory at test time and never written to the repository.
 *
 * <p>Usage: {@code java -cp <test classpath> dev.docassistant.fixtures.SamplePdfGenerator [output]}
 */
public final class SamplePdfGenerator {

    public static final String DEFAULT_OUTPUT = "samples/skeleton-sample.pdf";

    /** One entry per physical page. All text is written for this project and is public. */
    public static final List<String> PAGES = List.of("""
            Skeleton Sample Document
            This public sample was written for the AI Document Assistant project.
            It contains no confidential information of any kind.

            Chapter 1: Overview
            The Riverside Library team plans a modest renovation of its reading room.
            New shelving, brighter lighting and quieter heating are the main goals.
            The team meets every Tuesday to review progress and open questions.""", """
            Chapter 2: Schedule
            The Aurora project launch date is 14 March 2027.
            Preparation work begins in the autumn, after the budget is approved.
            The steering group reviews the timeline at the end of every month.

            Milestones are tracked in a shared plan that every member can read.""", """
            Chapter 3: Budget
            The renovation budget covers furniture, lighting and a small reserve.
            Spending is reported each quarter to the library board.
            Any change above five percent needs the board's written approval.

            End of the sample document.""");

    private SamplePdfGenerator() {}

    /**
     * u3 hostile-PDF samples, generated at test time; none is committed. {@code count} pages without any text
     * (a scanned-document stand-in).
     */
    public static byte[] blankPages(int count) {
        List<String> pages = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            pages.add(null);
        }
        return TestPdfs.pdf(pages);
    }

    /** One page carrying at least {@code characters} characters of public filler text. */
    public static byte[] textHeavy(int characters) {
        String line = "Riverside Library reading room renovation notes and schedule.";
        StringBuilder page = new StringBuilder();
        while (page.length() < characters) {
            if (!page.isEmpty()) {
                page.append('\n');
            }
            page.append(line);
        }
        return TestPdfs.pdf(List.of(page.toString()));
    }

    /** The first page of the skeleton sample, encrypted with a user password, so it cannot be opened without it. */
    public static byte[] encrypted() {
        try (PDDocument document = Loader.loadPDF(TestPdfs.pdf(List.of(PAGES.get(0))));
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            StandardProtectionPolicy policy =
                    new StandardProtectionPolicy("owner-secret", "user-secret", new AccessPermission());
            policy.setEncryptionKeyLength(128);
            document.protect(policy);
            document.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The skeleton sample cut off after its first 300 bytes: the signature is there, the rest is not. */
    public static byte[] truncated() {
        byte[] whole = TestPdfs.pdf(PAGES);
        return Arrays.copyOf(whole, 300);
    }

    public static void main(String[] args) throws IOException {
        Path output = Path.of(args.length > 0 ? args[0] : DEFAULT_OUTPUT);
        if (output.getParent() != null) {
            Files.createDirectories(output.getParent());
        }
        Files.write(output, TestPdfs.pdf(PAGES));
        System.out.println("Wrote " + output.toAbsolutePath());
    }
}
