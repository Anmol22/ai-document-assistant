package dev.docassistant.evaluation.samples;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SampleGeneratorTest {

    private static final String TEXT = """
            Page one talks about gardens and watering rules.

            A second paragraph on page one.
            =====
            Page two covers the compost bins and their opening hours.
            =====
            Page three lists the tool shed rules.
            """;

    @Test
    void twoGenerationsAreByteIdentical() throws Exception {
        byte[] first = SampleGenerator.generate(TEXT);
        Thread.sleep(25); // a clock-derived value in the file would differ after this pause
        byte[] second = SampleGenerator.generate(TEXT);

        assertThat(second).isEqualTo(first);
    }

    @Test
    void theFileCarriesNoDatesAndAFixedIdentifier() {
        String raw = new String(SampleGenerator.generate(TEXT), StandardCharsets.ISO_8859_1);

        assertThat(raw)
                .doesNotContain("/CreationDate")
                .doesNotContain("/ModDate")
                .doesNotContain("/Producer");
        assertThat(raw).contains("/ID");
    }

    @Test
    void pageCountEqualsTheNumberOfBlocks() {
        assertThat(SampleTextCheck.pageTexts(SampleGenerator.generate(TEXT))).hasSize(3);
        assertThat(SampleGenerator.pageBlocks(TEXT)).hasSize(3);
    }

    @Test
    void textExtractedFromAGeneratedPageEqualsItsSourceBlock() {
        List<String> blocks = SampleGenerator.pageBlocks(TEXT);
        List<String> pages = SampleTextCheck.pageTexts(SampleGenerator.generate(TEXT));

        for (int i = 0; i < blocks.size(); i++) {
            assertThat(pages.get(i)).isEqualTo(SampleTextCheck.normalise(blocks.get(i)));
        }
    }

    @Test
    void aLongParagraphWrapsAndStillExtractsAsOneLineOfText() {
        String paragraph = "word ".repeat(120).strip();

        List<String> pages = SampleTextCheck.pageTexts(SampleGenerator.generate(paragraph));

        assertThat(pages).containsExactly(paragraph);
    }

    @Test
    void aPageThatDoesNotFitIsRejected() {
        String tooLong = "word ".repeat(2000);

        assertThatThrownBy(() -> SampleGenerator.generate(tooLong))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("page 1")
                .hasMessageContaining("too long");
    }

    @Test
    void aCharacterTheFontCannotWriteIsRejected() {
        assertThatThrownBy(() -> SampleGenerator.generate("emoji 😀 here"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot write");
    }

    @Test
    void generateAllWritesAPdfBesideEveryTextFile(@TempDir Path folder) throws IOException {
        Files.writeString(folder.resolve("one.txt"), TEXT);
        Files.writeString(folder.resolve("two.txt"), "A single page.");
        Files.writeString(folder.resolve("ignored.md"), "not a source");

        List<Path> written = SampleGenerator.generateAll(folder);

        assertThat(written).extracting(p -> p.getFileName().toString()).containsExactly("one.pdf", "two.pdf");
        assertThat(Files.readAllBytes(folder.resolve("one.pdf"))).isEqualTo(SampleGenerator.generate(TEXT));
        assertThat(folder.resolve("ignored.pdf")).doesNotExist();
    }

    @Test
    void mainWritesThePdfsOfTheFolderAndRejectsABadCall(@TempDir Path folder) throws IOException {
        Files.writeString(folder.resolve("only.txt"), "One page of text.");

        SampleGenerator.main(new String[] {folder.toString()});

        assertThat(folder.resolve("only.pdf")).exists();
        assertThatThrownBy(() -> SampleGenerator.main(new String[0])).isInstanceOf(IllegalArgumentException.class);
    }
}
