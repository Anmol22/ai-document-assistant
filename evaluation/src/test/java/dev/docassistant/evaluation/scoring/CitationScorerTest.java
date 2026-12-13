package dev.docassistant.evaluation.scoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** One row per combination of NFR3.7. Written before the scorer (NFR9.3). */
class CitationScorerTest {

    private static final String DOC_A = "doc-a";
    private static final String DOC_B = "doc-b";
    private static final int PAGE = 3;

    private final CitationScorer scorer = new CitationScorer();

    private static Optional<AnswerView> answered(Citation... citations) {
        return Optional.of(new AnswerView(true, List.of(citations)));
    }

    private static Optional<AnswerView> declined() {
        return Optional.of(new AnswerView(false, List.of()));
    }

    static Stream<Arguments> answerableRows() {
        return Stream.of(
                Arguments.of("match", answered(new Citation(DOC_A, 3)), Outcome.MATCHED),
                Arguments.of(
                        "match plus a neighbouring page of the same document",
                        answered(new Citation(DOC_A, 3), new Citation(DOC_A, 4)),
                        Outcome.MATCHED),
                Arguments.of(
                        "neighbouring page listed first, then the match",
                        answered(new Citation(DOC_A, 2), new Citation(DOC_A, 3)),
                        Outcome.MATCHED),
                Arguments.of(
                        "match plus another document",
                        answered(new Citation(DOC_A, 3), new Citation(DOC_B, 1)),
                        Outcome.WRONG_CITATION),
                Arguments.of("wrong page only", answered(new Citation(DOC_A, 5)), Outcome.WRONG_CITATION),
                Arguments.of(
                        "another document only, same page number",
                        answered(new Citation(DOC_B, 3)),
                        Outcome.WRONG_CITATION),
                Arguments.of("answered without any citation", answered(), Outcome.WRONG_CITATION),
                Arguments.of("declined", declined(), Outcome.DECLINED),
                Arguments.of(
                        "declined with stray citations is still a decline",
                        Optional.of(new AnswerView(false, List.of(new Citation(DOC_B, 1)))),
                        Outcome.DECLINED),
                Arguments.of("error, timeout or unreadable body", Optional.empty(), Outcome.ERROR));
    }

    @ParameterizedTest(name = "answerable: {0}")
    @MethodSource("answerableRows")
    void scoresAnAnswerableCase(String row, Optional<AnswerView> answer, Outcome expected) {
        assertThat(scorer.score(true, DOC_A, PAGE, answer)).as(row).isEqualTo(expected);
    }

    static Stream<Arguments> unanswerableRows() {
        return Stream.of(
                Arguments.of("declined", declined(), Outcome.DECLINED),
                Arguments.of(
                        "answered with a citation", answered(new Citation(DOC_A, 3)), Outcome.ANSWERED_UNANSWERABLE),
                Arguments.of("answered without a citation", answered(), Outcome.ANSWERED_UNANSWERABLE),
                Arguments.of("error, timeout or unreadable body", Optional.empty(), Outcome.ERROR));
    }

    @ParameterizedTest(name = "unanswerable: {0}")
    @MethodSource("unanswerableRows")
    void scoresAnUnanswerableCase(String row, Optional<AnswerView> answer, Outcome expected) {
        assertThat(scorer.score(false, null, 0, answer)).as(row).isEqualTo(expected);
    }

    @Test
    void theDocumentIdDecidesNotTheFileName() {
        // The scorer compares ids only: a citation to an id outside the run never matches.
        assertThat(scorer.score(true, DOC_A, PAGE, answered(new Citation("other-run-id", 3))))
                .isEqualTo(Outcome.WRONG_CITATION);
    }

    @Test
    void theExpectedPageIsExactNotARange() {
        assertThat(scorer.score(true, DOC_A, 1, answered(new Citation(DOC_A, 1))))
                .isEqualTo(Outcome.MATCHED);
        assertThat(scorer.score(true, DOC_A, 1, answered(new Citation(DOC_A, 2))))
                .isEqualTo(Outcome.WRONG_CITATION);
    }
}
