package dev.docassistant.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Test-first cases for page mapping and chunking (BR2.1-BR2.4, AC2.2.2), written before {@link
 * PageChunker} exists.
 */
class PageChunkerTest {

    private static final int CHUNK_SIZE = 1000;
    private static final int OVERLAP = 150;

    private final PageChunker chunker = new PageChunker(CHUNK_SIZE, OVERLAP);

    @Test
    void shortPageIsExactlyOneChunk() {
        List<ChunkDraft> chunks = chunker.chunk(List.of(new PageText(1, "A short page about the Aurora project.")));

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).pageNumber()).isEqualTo(1);
        assertThat(chunks.get(0).chunkIndex()).isZero();
        assertThat(chunks.get(0).text()).isEqualTo("A short page about the Aurora project.");
    }

    @Test
    void longPageCutsAtParagraphBreakBeforeChunkSize() {
        String firstParagraph = sentences("First paragraph sentence number %d is here.", 15); // ~ 650 chars
        String secondParagraph = sentences("Second paragraph sentence number %d follows.", 20);
        String text = firstParagraph + "\n\n" + secondParagraph;
        assertThat(firstParagraph.length()).isLessThan(CHUNK_SIZE).isGreaterThan(OVERLAP);

        List<ChunkDraft> chunks = chunker.chunk(List.of(new PageText(7, text)));

        assertThat(chunks).hasSizeGreaterThanOrEqualTo(2);
        assertThat(chunks.get(0).text()).isEqualTo(firstParagraph.strip());
        // The next chunk starts about OVERLAP characters before the cut, from the same page.
        String tailOfFirst = firstParagraph.substring(firstParagraph.length() - 100);
        assertThat(chunks.get(1).text()).contains(tailOfFirst.strip());
        assertThat(chunks.get(1).text()).contains("Second paragraph sentence number 0");
        assertThat(chunks).allSatisfy(c -> assertThat(c.pageNumber()).isEqualTo(7));
    }

    @Test
    void longPageWithoutParagraphBreakCutsAtSentenceBoundary() {
        String text = sentences("Sentence %d of a single long paragraph without breaks.", 40);

        List<ChunkDraft> chunks = chunker.chunk(List.of(new PageText(2, text)));

        assertThat(chunks).hasSizeGreaterThan(1);
        assertThat(chunks.get(0).text()).endsWith(".");
        assertThat(chunks.get(0).text().length()).isLessThanOrEqualTo(CHUNK_SIZE);
    }

    @Test
    void longPageWithoutAnyBoundaryIsHardCut() {
        String text = "x".repeat(2500);

        List<ChunkDraft> chunks = chunker.chunk(List.of(new PageText(1, text)));

        assertThat(chunks).hasSizeGreaterThanOrEqualTo(3);
        assertThat(chunks.get(0).text()).hasSize(CHUNK_SIZE);
        assertThat(String.join("", chunks.stream().map(ChunkDraft::text).toList()))
                .hasSizeGreaterThanOrEqualTo(text.length());
    }

    @Test
    void overlapIsAboutOneHundredFiftyCharactersFromTheSamePage() {
        String text = "y".repeat(1800);

        List<ChunkDraft> chunks = chunker.chunk(List.of(new PageText(4, text)));

        // Hard cut at 1000, next chunk starts at 1000 - 150 = 850, so it holds the remaining 950.
        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(1).text()).hasSize(1800 - (CHUNK_SIZE - OVERLAP));
        assertThat(chunks.get(1).pageNumber()).isEqualTo(4);
    }

    @Test
    void pageThreeAndPageFourBoundaryNeverSharesAChunk() {
        String page3 = sentences("Page three content line %d ends here.", 3) + " The final words of page three.";
        String page4 = "Page four starts with these words. " + sentences("Page four content line %d.", 3);

        List<ChunkDraft> chunks = chunker.chunk(List.of(new PageText(3, page3), new PageText(4, page4)));

        assertThat(chunks).hasSize(2);
        ChunkDraft third = chunks.get(0);
        ChunkDraft fourth = chunks.get(1);
        assertThat(third.pageNumber()).isEqualTo(3);
        assertThat(fourth.pageNumber()).isEqualTo(4);
        assertThat(third.text()).contains("final words of page three").doesNotContain("Page four");
        assertThat(fourth.text()).contains("Page four starts").doesNotContain("page three");
        assertThat(fourth.chunkIndex()).isZero();
    }

    @Test
    void longPagesNeverCarryOverlapAcrossThePageBoundary() {
        String page3 = sentences("Third page sentence %d is long enough to matter.", 40);
        String page4 = sentences("Fourth page sentence %d is long enough to matter.", 40);

        List<ChunkDraft> chunks = chunker.chunk(List.of(new PageText(3, page3), new PageText(4, page4)));

        assertThat(chunks).allSatisfy(c -> {
            if (c.pageNumber() == 3) {
                assertThat(c.text()).doesNotContain("Fourth page");
            } else {
                assertThat(c.pageNumber()).isEqualTo(4);
                assertThat(c.text()).doesNotContain("Third page");
            }
        });
        assertThat(chunks).extracting(ChunkDraft::pageNumber).containsOnly(3, 4);
    }

    @Test
    @Timeout(5)
    void everyChunkAdvancesEvenWhenBoundariesFallInsideTheOverlapWindow() {
        // Sentence boundaries every 20 characters: many candidates fall inside the overlap window.
        String text = "Tiny sentence here. ".repeat(200);

        List<ChunkDraft> chunks = chunker.chunk(List.of(new PageText(1, text)));

        assertThat(chunks).hasSizeLessThan(10);
        int previousStart = -1;
        for (ChunkDraft chunk : chunks) {
            int start = indexOfChunk(text, chunk, previousStart);
            assertThat(start).isGreaterThan(previousStart);
            previousStart = start;
        }
    }

    @Test
    void emptyAndWhitespaceOnlyChunksAreDropped() {
        List<ChunkDraft> chunks = chunker.chunk(List.of(
                new PageText(1, "   \n\n\t  "),
                new PageText(2, ""),
                new PageText(3, "Real text."),
                new PageText(4, "z".repeat(1000) + " ".repeat(500))));

        assertThat(chunks).isNotEmpty();
        assertThat(chunks).allSatisfy(c -> assertThat(c.text().isBlank()).isFalse());
        assertThat(chunks).extracting(ChunkDraft::pageNumber).doesNotContain(1, 2);

        // BR2.4: the dropped candidates are counted for the ingestion log.
        PageChunker.Chunking counted = chunker.chunkCounting(List.of(
                new PageText(1, "   \n\n\t  "),
                new PageText(2, ""),
                new PageText(3, "Real text."),
                new PageText(4, "z".repeat(1000) + " ".repeat(500))));
        assertThat(counted.droppedEmpty()).isEqualTo(2);
        assertThat(counted.chunks()).isEqualTo(chunks);
        assertThat(chunker.chunkCounting(List.of(new PageText(1, "Only real text.")))
                        .droppedEmpty())
                .isZero();
    }

    @Test
    void chunksAreBoundedByChunkSizePlusAllowance() {
        String text = sentences("A somewhat longer sentence number %d carrying words and more words.", 120)
                + "\n\n"
                + "w".repeat(3000);

        List<ChunkDraft> chunks = chunker.chunk(List.of(new PageText(1, text)));

        assertThat(chunks).allSatisfy(c -> assertThat(c.text().length()).isLessThanOrEqualTo(CHUNK_SIZE + 200));
    }

    @Test
    void chunkIndexesAreSequentialPerPage() {
        String longText = sentences("Sentence %d for index checks on a long page.", 80);

        List<ChunkDraft> chunks = chunker.chunk(
                List.of(new PageText(1, longText), new PageText(2, "Short page two."), new PageText(3, longText)));

        for (int page = 1; page <= 3; page++) {
            int p = page;
            List<Integer> indexes = chunks.stream()
                    .filter(c -> c.pageNumber() == p)
                    .map(ChunkDraft::chunkIndex)
                    .toList();
            List<Integer> expected = new ArrayList<>();
            for (int i = 0; i < indexes.size(); i++) {
                expected.add(i);
            }
            assertThat(indexes).isNotEmpty().isEqualTo(expected);
        }
    }

    @Test
    void rejectsOverlapThatIsNotSmallerThanChunkSize() {
        assertThatThrownBy(() -> new PageChunker(100, 100)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PageChunker(0, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    private static String sentences(String template, int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                sb.append(' ');
            }
            sb.append(template.formatted(i));
        }
        return sb.toString();
    }

    private static int indexOfChunk(String source, ChunkDraft chunk, int after) {
        int index = source.indexOf(chunk.text(), after + 1);
        assertThat(index)
                .as("chunk text must come from the page, after the previous start")
                .isGreaterThanOrEqualTo(0);
        return index;
    }
}
