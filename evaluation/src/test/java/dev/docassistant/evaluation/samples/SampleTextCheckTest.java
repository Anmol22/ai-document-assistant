package dev.docassistant.evaluation.samples;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.docassistant.evaluation.cases.CaseFile;
import dev.docassistant.evaluation.cases.DataSetException;
import dev.docassistant.evaluation.cases.EvaluationCase;
import dev.docassistant.evaluation.cases.WarmUpQuestion;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SampleTextCheckTest {

    private static final String A_TEXT = """
            The garden opens at dawn. The bluefin compost rule applies to every plot.
            =====
            Watering happens on Tuesday evenings only.
            =====
            The shed code is changed each season and a long phrase about marigold
            borders wraps across two printed lines in this page.
            """;

    private static final String B_TEXT = """
            Library cards expire after two years.
            =====
            Quiet hours start at six. The word marigold appears here too.
            """;

    private static final SampleSet SAMPLES = new SampleSet(Map.of(
            "a.pdf", SampleGenerator.generate(A_TEXT),
            "b.pdf", SampleGenerator.generate(B_TEXT)));

    private static CaseFile file(EvaluationCase... cases) {
        return new CaseFile(new WarmUpQuestion("warm"), List.of(cases));
    }

    private static EvaluationCase answerable(String phrase, String sample, int page) {
        return new EvaluationCase("E01", "q", true, sample, page, phrase);
    }

    private static EvaluationCase unanswerable(String phrase) {
        return new EvaluationCase("U01", "q", false, null, null, phrase);
    }

    @Test
    void aPhraseOnItsExpectedPageOnlyPasses() {
        SampleTextCheck.check(
                file(
                        answerable("bluefin compost rule", "a.pdf", 1),
                        answerable("Tuesday evenings", "a.pdf", 2),
                        answerable("expire after two years", "b.pdf", 1),
                        unanswerable("telescope rental")),
                SAMPLES);
    }

    @Test
    void aPhraseThatWrapsAcrossTwoPrintedLinesIsStillFound() {
        SampleTextCheck.check(file(answerable("about marigold borders wraps across", "a.pdf", 3)), SAMPLES);
    }

    @Test
    void aPhraseOnTheWrongPageIsRejected() {
        assertThatThrownBy(() -> SampleTextCheck.check(file(answerable("Tuesday evenings", "a.pdf", 1)), SAMPLES))
                .isInstanceOf(DataSetException.class)
                .hasMessageContaining("E01")
                .hasMessageContaining("also on page 2 of a.pdf");
    }

    @Test
    void aPhraseOnTwoPagesIsRejected() {
        // "marigold" is on page 3 of a.pdf and page 2 of b.pdf.
        assertThatThrownBy(() -> SampleTextCheck.check(file(answerable("marigold", "a.pdf", 3)), SAMPLES))
                .isInstanceOf(DataSetException.class)
                .hasMessageContaining("E01")
                .hasMessageContaining("also on page 2 of b.pdf");
    }

    @Test
    void aMissingPhraseIsRejected() {
        assertThatThrownBy(() -> SampleTextCheck.check(file(answerable("nowhere to be found", "a.pdf", 1)), SAMPLES))
                .isInstanceOf(DataSetException.class)
                .hasMessageContaining("not on page 1 of a.pdf")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("nowhere to be found"));
    }

    @Test
    void anUnanswerablePhraseThatIsPresentIsRejected() {
        assertThatThrownBy(() -> SampleTextCheck.check(file(unanswerable("Quiet hours start at six")), SAMPLES))
                .isInstanceOf(DataSetException.class)
                .hasMessageContaining("U01")
                .hasMessageContaining("unanswerable")
                .hasMessageContaining("page 2 of b.pdf");
    }

    @Test
    void comparisonIsCaseSensitive() {
        assertThatThrownBy(() -> SampleTextCheck.check(file(answerable("tuesday evenings", "a.pdf", 2)), SAMPLES))
                .isInstanceOf(DataSetException.class);
    }

    @Test
    void normalisationCollapsesWhitespaceAndRemovesSoftHyphens() {
        assertThat(SampleTextCheck.normalise("  a\n\n b\t c  ")).isEqualTo("a b c");
        assertThat(SampleTextCheck.normalise("com­post")).isEqualTo("compost");
        assertThat(SampleTextCheck.normalise("Case")).isEqualTo("Case");
    }

    @Test
    void pageCountsListEverySample() {
        assertThat(SampleTextCheck.pageCounts(SAMPLES))
                .containsEntry("a.pdf", 3)
                .containsEntry("b.pdf", 2);
    }

    @Test
    void aFileThatIsNotAPdfIsRejected() {
        SampleSet broken = new SampleSet(Map.of("x.pdf", "not a pdf".getBytes()));

        assertThatThrownBy(() -> SampleTextCheck.pageTexts(broken.pdf("x.pdf"))).isInstanceOf(DataSetException.class);
    }
}
