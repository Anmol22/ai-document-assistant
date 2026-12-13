package dev.docassistant.answering;

import static org.assertj.core.api.Assertions.assertThat;

import dev.docassistant.answering.Answer.Outcome;
import dev.docassistant.answering.Answer.Reason;
import dev.docassistant.answering.ReplyInterpreter.Interpretation;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Test-first cases for reply interpretation (WF-B; BR8.2-BR8.6; NFR3.2, NFR3.3, NFR3.6, NFR12.10), written
 * before {@link ReplyInterpreter} exists. Every case supplies n = 3 sources unless it says otherwise.
 */
class ReplyInterpreterTest {

    private static final int N = 3;
    private static final Optional<String> STOP = Optional.of("stop");

    private static Interpretation interpret(String reply) {
        return ReplyInterpreter.interpret(reply, STOP, N);
    }

    @Nested
    class ValidLabels {

        @ParameterizedTest
        @CsvSource(
                delimiter = '|',
                value = {
                    "Launch is in March [S2].       | 2",
                    "Launch is in March [s2].       | 2",
                    "Launch is in March [S1, S3].   | 1;3",
                    "Launch is in March [S1,S3].    | 1;3",
                    "Launch is in March [ S2 ].     | 2",
                    "Launch is in March [S3][S1].   | 3;1",
                    "Launch is in March [ s1 ,S2 ]. | 1;2"
                })
        void wellFormedLabelsAreReadAndTheTextIsKeptExactly(String reply, String expected) {
            Interpretation result = interpret(reply);

            assertThat(result.outcome()).isEqualTo(Outcome.ANSWERED);
            assertThat(result.reason()).isEqualTo(Reason.NONE);
            assertThat(result.validLabels()).containsExactlyElementsOf(labels(expected));
            assertThat(result.cleanedText()).isEqualTo(reply);
            assertThat(result.invalidLabelCount()).isZero();
        }

        @Test
        void validLabelsComeInFirstReferenceOrderWithoutDuplicates() {
            Interpretation result = interpret("Start [S3], then [S1], back to [S3, S2], and [s1] again.");

            assertThat(result.validLabels()).containsExactly(3, 1, 2);
            assertThat(result.cleanedText()).isEqualTo("Start [S3], then [S1], back to [S3, S2], and [s1] again.");
        }

        @Test
        void aLabelEqualToTheSourceCountIsValidAndOneMoreIsNot() {
            Interpretation result = ReplyInterpreter.interpret("Edge [S5] and [S6].", STOP, 5);

            assertThat(result.validLabels()).containsExactly(5);
            assertThat(result.invalidLabelCount()).isEqualTo(1);
            assertThat(result.cleanedText()).isEqualTo("Edge [S5] and.");
        }
    }

    @Nested
    class NotLabels {

        @ParameterizedTest
        @ValueSource(strings = {"(S2)", "S2", "[S 2]", "[Source 2]", "[S2a]", "[S]", "[S-1]", "[S1 S2]", "[S1, foo]"})
        void otherFormsAreLeftAsPlainText(String form) {
            String reply = "Fact " + form + " and more [S1].";

            Interpretation result = interpret(reply);

            assertThat(result.outcome()).isEqualTo(Outcome.ANSWERED);
            assertThat(result.validLabels()).containsExactly(1);
            assertThat(result.cleanedText()).isEqualTo(reply);
            assertThat(result.invalidLabelCount()).isZero();
        }

        @ParameterizedTest
        @ValueSource(strings = {"(S2)", "S2", "[S 2]", "[Source 2]", "[S2a]"})
        void aReplyCitingOnlyThroughOtherFormsHasNoValidLabel(String form) {
            Interpretation result = interpret("The launch is in March " + form + ".");

            assertThat(result.outcome()).isEqualTo(Outcome.NOT_IN_DOCUMENTS);
            assertThat(result.reason()).isEqualTo(Reason.NO_VALID_LABEL);
            assertThat(result.validLabels()).isEmpty();
        }
    }

    @Nested
    class InvalidItems {

        @ParameterizedTest
        @CsvSource(
                delimiter = '|',
                value = {
                    "Fact [S0] and more [S1].            | Fact and more [S1].              | 1",
                    "Fact [S01] and more [S1].           | Fact and more [S1].              | 1",
                    "Fact [S9] and more [S1].            | Fact and more [S1].              | 1",
                    "Fact [S4] and more [S1].            | Fact and more [S1].              | 1",
                    "Fact [S1, S9].                      | Fact [S1].                       | 1",
                    "Fact [S9, S2, S0].                  | Fact [S2].                       | 2",
                    "Fact [S0, S9] and more [S1].        | Fact and more [S1].              | 2",
                    "Fact [S99999999999999] and [S2].    | Fact and [S2].                   | 1",
                    "Launch is 14 March 2027 [S2][S9].   | Launch is 14 March 2027 [S2].    | 1",
                    "It is in [S1, S4] and [S1].         | It is in [S1] and [S1].          | 1"
                })
        void invalidItemsAreStrippedAndCounted(String reply, String cleaned, int invalid) {
            Interpretation result = interpret(reply);

            assertThat(result.outcome()).isEqualTo(Outcome.ANSWERED);
            assertThat(result.cleanedText()).isEqualTo(cleaned);
            assertThat(result.invalidLabelCount()).isEqualTo(invalid);
        }

        @Test
        void aStrippedLabelNeverBecomesACitation() {
            Interpretation result = interpret("It is in [S1, S4] and [S1].");

            assertThat(result.validLabels()).containsExactly(1);
        }

        @Test
        void withNoSourcesEveryLabelIsInvalid() {
            Interpretation result = ReplyInterpreter.interpret("Fact [S1].", STOP, 0);

            assertThat(result.outcome()).isEqualTo(Outcome.NOT_IN_DOCUMENTS);
            assertThat(result.reason()).isEqualTo(Reason.NO_VALID_LABEL);
            assertThat(result.invalidLabelCount()).isEqualTo(1);
        }
    }

    @Nested
    class DeclineToken {

        @ParameterizedTest
        @ValueSource(
                strings = {
                    "NOT_FOUND",
                    "NOT_FOUND.",
                    "(NOT_FOUND)",
                    "  NOT_FOUND  ",
                    "Probably June [S1]. NOT_FOUND",
                    "NOT_FOUND [S1, S2]",
                    "The answer:\nNOT_FOUND"
                })
        void theExactUpperCaseTokenIsADeclineWhateverElseTheReplyHolds(String reply) {
            Interpretation result = interpret(reply);

            assertThat(result.outcome()).isEqualTo(Outcome.NOT_IN_DOCUMENTS);
            assertThat(result.reason()).isEqualTo(Reason.DECLINED);
            assertThat(result.validLabels()).isEmpty();
            assertThat(result.cleanedText()).isEmpty();
        }

        @ParameterizedTest
        @ValueSource(strings = {"not_found", "Not_Found", "NOT_FOUNDATION", "X_NOT_FOUND", "NOT_FOUND1", "not found"})
        void lookAlikesAreNotADecline(String token) {
            Interpretation result = interpret("The sources say March " + token + " [S1].");

            assertThat(result.outcome()).isEqualTo(Outcome.ANSWERED);
            assertThat(result.reason()).isEqualTo(Reason.NONE);
            assertThat(result.validLabels()).containsExactly(1);
        }
    }

    @Nested
    class NotFoundReasons {

        @Test
        void noLabelAtAllIsNoValidLabel() {
            Interpretation result = interpret("The sources don't say.");

            assertThat(result.outcome()).isEqualTo(Outcome.NOT_IN_DOCUMENTS);
            assertThat(result.reason()).isEqualTo(Reason.NO_VALID_LABEL);
            assertThat(result.cleanedText()).isEmpty();
        }

        @Test
        void onlyInvalidLabelsIsNoValidLabel() {
            Interpretation result = interpret("[S7]");

            assertThat(result.outcome()).isEqualTo(Outcome.NOT_IN_DOCUMENTS);
            assertThat(result.reason()).isEqualTo(Reason.NO_VALID_LABEL);
            assertThat(result.invalidLabelCount()).isEqualTo(1);
            assertThat(result.validLabels()).isEmpty();
        }

        @ParameterizedTest
        @ValueSource(strings = {"[S2]", "  [S2]  ", "[S1][S2]", "[S1, S2] [S3]", "[S2]\n"})
        void onlyLabelMarkersIsABlankReply(String reply) {
            Interpretation result = interpret(reply);

            assertThat(result.outcome()).isEqualTo(Outcome.NOT_IN_DOCUMENTS);
            assertThat(result.reason()).isEqualTo(Reason.BLANK_REPLY);
            assertThat(result.validLabels()).isEmpty();
            assertThat(result.cleanedText()).isEmpty();
        }

        @ParameterizedTest
        @ValueSource(strings = {"", " ", "\n\t ", "  "})
        void emptyOrWhitespaceTextIsABlankReply(String reply) {
            Interpretation result = interpret(reply);

            assertThat(result.outcome()).isEqualTo(Outcome.NOT_IN_DOCUMENTS);
            assertThat(result.reason()).isEqualTo(Reason.BLANK_REPLY);
        }

        @Test
        void nullTextIsABlankReply() {
            Interpretation result = ReplyInterpreter.interpret(null, STOP, N);

            assertThat(result.reason()).isEqualTo(Reason.BLANK_REPLY);
        }

        @ParameterizedTest
        @ValueSource(strings = {"length", "LENGTH"})
        void aReplyCutOffByTheTokenLimitIsTruncatedEvenWithValidLabels(String finishReason) {
            Interpretation result =
                    ReplyInterpreter.interpret("The launch is in March [S2] and then", Optional.of(finishReason), N);

            assertThat(result.outcome()).isEqualTo(Outcome.NOT_IN_DOCUMENTS);
            assertThat(result.reason()).isEqualTo(Reason.TRUNCATED);
            assertThat(result.validLabels()).isEmpty();
            assertThat(result.cleanedText()).isEmpty();
        }

        @Test
        void aMissingFinishReasonCountsAsComplete() {
            Interpretation result = ReplyInterpreter.interpret("The launch is in March [S2].", Optional.empty(), N);

            assertThat(result.outcome()).isEqualTo(Outcome.ANSWERED);
            assertThat(result.validLabels()).containsExactly(2);
        }

        @Test
        void aMissingFinishReasonStillGoesThroughTheLabelRules() {
            Interpretation result = ReplyInterpreter.interpret("The launch is in March.", Optional.empty(), N);

            assertThat(result.reason()).isEqualTo(Reason.NO_VALID_LABEL);
        }
    }

    @Nested
    class WorkedExamples {

        /** The functional-spec WF-B table, with 3 sources. */
        @ParameterizedTest
        @CsvSource(
                delimiter = '|',
                quoteCharacter = '"',
                value = {
                    "Launch is 14 March 2027 [S2].       | ANSWERED         | NONE           | 2",
                    "Launch is 14 March 2027 [S2][S9].   | ANSWERED         | NONE           | 2",
                    "It is in [S1, S4] and [S1].         | ANSWERED         | NONE           | 1",
                    "The sources don't say.              | NOT_IN_DOCUMENTS | NO_VALID_LABEL |",
                    "NOT_FOUND                           | NOT_IN_DOCUMENTS | DECLINED       |",
                    "Probably June [S1]. NOT_FOUND       | NOT_IN_DOCUMENTS | DECLINED       |",
                    "[S7]                                | NOT_IN_DOCUMENTS | NO_VALID_LABEL |",
                    "[S2]                                | NOT_IN_DOCUMENTS | BLANK_REPLY    |"
                })
        void matchTheSpecification(String reply, Outcome outcome, Reason reason, String expected) {
            Interpretation result = interpret(reply);

            assertThat(result.outcome()).isEqualTo(outcome);
            assertThat(result.reason()).isEqualTo(reason);
            assertThat(result.validLabels()).containsExactlyElementsOf(labels(expected));
        }
    }

    private static List<Integer> labels(String expected) {
        if (expected == null || expected.isBlank()) {
            return List.of();
        }
        return java.util.Arrays.stream(expected.split(";"))
                .map(String::strip)
                .map(Integer::valueOf)
                .toList();
    }
}
