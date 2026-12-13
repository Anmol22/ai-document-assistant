package dev.docassistant.answering;

import static org.assertj.core.api.Assertions.assertThat;

import dev.docassistant.index.RetrievedChunk;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Test-first cases for citations (BR8.3, BR8.6, NFR3.3; u1 BR4.3-BR4.5), written before the change. u2
 * builds citations from {@link ReplyInterpreter}'s valid-label list, not by re-reading the reply text.
 */
class CitationAssemblerTest {

    private static final UUID DOC_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID DOC_B = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private final CitationAssembler assembler = new CitationAssembler(200);

    /** Five supplied chunks S1..S5 on distinct pages. */
    private final List<RetrievedChunk> chunks = List.of(
            chunk(DOC_A, "alpha.pdf", 1, "Chunk one text on page one."),
            chunk(DOC_A, "alpha.pdf", 2, "Chunk two text on page two."),
            chunk(DOC_B, "bravo.pdf", 5, "Chunk three text on page five."),
            chunk(DOC_B, "bravo.pdf", 6, "Chunk four text on page six."),
            chunk(DOC_B, "bravo.pdf", 9, "Chunk five text on page nine."));

    /** The reply goes through the interpreter, then its valid labels through the assembler. */
    private List<Citation> cite(String reply, List<RetrievedChunk> supplied) {
        return assembler.assemble(
                ReplyInterpreter.interpret(reply, Optional.of("stop"), supplied.size())
                        .validLabels(),
                supplied);
    }

    @Test
    void twoDistinctLabelsGiveTwoCitationsWithTheirOwnPages() {
        List<Citation> citations = cite("The answer [S1] and more [S3].", chunks);

        assertThat(citations).hasSize(2);
        assertThat(citations.get(0)).isEqualTo(new Citation(DOC_A, "alpha.pdf", 1, "Chunk one text on page one."));
        assertThat(citations.get(1)).isEqualTo(new Citation(DOC_B, "bravo.pdf", 5, "Chunk three text on page five."));
    }

    @Test
    void repeatedLabelGivesOneCitation() {
        List<Citation> citations = cite("First [S2]. Again [S2]. Once more [S2].", chunks);

        assertThat(citations).hasSize(1);
        assertThat(citations.get(0).documentId()).isEqualTo(DOC_A);
        assertThat(citations.get(0).page()).isEqualTo(2);
    }

    @Test
    void labelBeyondTheSuppliedChunksIsIgnored() {
        List<Citation> citations = cite("Made up [S9] but real [S4].", chunks);

        assertThat(citations).extracting(Citation::page).containsExactly(6);
    }

    @Test
    void lowerCaseLabelIsNowValid() {
        // NFR3.3 supersedes the u1 case that ignored [s2].
        List<Citation> citations = cite("Lower case [s2] counts.", chunks);

        assertThat(citations).extracting(Citation::page).containsExactly(2);
    }

    @Test
    void listLabelsGiveOneCitationEach() {
        List<Citation> citations = cite("Both say so [S4, S1].", chunks);

        assertThat(citations).extracting(Citation::page).containsExactly(6, 1);
    }

    @Test
    void malformedLabelsAreIgnored() {
        List<Citation> citations = cite("Bad [S] and [S0] and [S01] and [S 1] and [S-1] and (S2) and S3.", chunks);

        assertThat(citations).isEmpty();
    }

    @Test
    void answerWithoutLabelsGivesNoCitations() {
        assertThat(cite("No labels at all.", chunks)).isEmpty();
        assertThat(cite("[S1]", List.of())).isEmpty();
    }

    @Test
    void theAssemblerItselfIgnoresOutOfRangeAndRepeatedLabels() {
        // Defence in depth: even a wrong label list cannot invent or duplicate a source.
        List<Citation> citations = assembler.assemble(List.of(0, 2, 6, 2, -1, 5), chunks);

        assertThat(citations).extracting(Citation::page).containsExactly(2, 9);
    }

    @Test
    void excerptIsAtMostTwoHundredCharactersFromTheChunksOwnText() {
        String longText = "Long chunk text. ".repeat(40); // 680 characters
        List<RetrievedChunk> supplied = List.of(chunk(DOC_A, "alpha.pdf", 3, longText));

        Citation citation = cite("See [S1].", supplied).get(0);

        assertThat(citation.excerpt()).hasSizeLessThanOrEqualTo(200);
        assertThat(longText).startsWith(citation.excerpt());
    }

    @Test
    void excerptLengthIsConfigurable() {
        CitationAssembler shortExcerpts = new CitationAssembler(10);

        Citation citation = shortExcerpts.assemble(List.of(1), chunks).get(0);

        assertThat(citation.excerpt()).isEqualTo("Chunk one ");
    }

    @Test
    void citationsComeInFirstReferenceOrder() {
        List<Citation> citations = cite("Start [S5], then [S1], back to [S5], then [S3].", chunks);

        assertThat(citations).extracting(Citation::page).containsExactly(9, 1, 5);
    }

    @Test
    void citationRecordHasNoScoreComponent() {
        List<String> components = Arrays.stream(Citation.class.getRecordComponents())
                .map(RecordComponent::getName)
                .toList();

        assertThat(components).containsExactly("documentId", "fileName", "page", "excerpt");
        assertThat(new ArrayList<>(components))
                .noneMatch(name -> name.toLowerCase().contains("score"));
    }

    private static RetrievedChunk chunk(UUID documentId, String fileName, int page, String text) {
        return new RetrievedChunk(UUID.randomUUID(), documentId, fileName, page, text, 0.9);
    }
}
