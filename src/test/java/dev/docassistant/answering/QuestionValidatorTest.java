package dev.docassistant.answering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.docassistant.operations.ErrorCode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class QuestionValidatorTest {

    private static final String EMOJI = "😀"; // one code point, two UTF-16 units

    private final QuestionValidator validator = new QuestionValidator(100);

    @Test
    void aQuestionOfExactly2000CodePointsIsAccepted() {
        assertThat(validator
                        .validate(new QuestionRequest("q".repeat(2000), null))
                        .text())
                .hasSize(2000);
        // 2,000 emoji are 4,000 UTF-16 units but 2,000 code points: still within the limit.
        assertThat(validator
                        .validate(new QuestionRequest(EMOJI.repeat(2000), null))
                        .text())
                .hasSize(4000);
    }

    @Test
    void aQuestionOf2001CodePointsIsRejectedStatingTheLimit() {
        assertInvalid(
                new QuestionRequest("q".repeat(2001), null), "question", "question must be at most 2000 characters");
        assertInvalid(
                new QuestionRequest(EMOJI.repeat(2001), null), "question", "question must be at most 2000 characters");
    }

    @Test
    void theLengthIsCountedBeforeTrimming() {
        assertInvalid(
                new QuestionRequest("  " + "q".repeat(1999), null),
                "question",
                "question must be at most 2000 characters");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\t\n", "   　"})
    void blankOrUnicodeWhitespaceQuestionsAreRejected(String question) {
        assertInvalid(new QuestionRequest(question, null), "question", "question must not be blank");
    }

    @Test
    void aMissingQuestionIsRejected() {
        assertInvalid(new QuestionRequest(null, null), "question", "question must not be blank");
        assertInvalid(null, "question", "question must not be blank");
    }

    @Test
    void theQuestionIsStrippedAndAnAbsentScopeMeansTheWholeLibrary() {
        QuestionValidator.ValidQuestion valid = validator.validate(new QuestionRequest("  When?  ", null));

        assertThat(valid.text()).isEqualTo("When?");
        assertThat(valid.documentIds()).isEmpty();
        assertThat(valid.toString()).doesNotContain("When");
    }

    @Test
    void anEmptyDocumentIdListIsRejected() {
        assertInvalid(
                new QuestionRequest("q", List.of()),
                "documentIds",
                "documentIds must not be empty; omit the field to search everything");
    }

    @Test
    void duplicatesAreMergedKeepingFirstOrder() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();

        QuestionValidator.ValidQuestion valid = validator.validate(new QuestionRequest("q", List.of(a, b, a, b, a)));

        assertThat(valid.documentIds())
                .hasValueSatisfying(ids -> assertThat(ids).containsExactly(a, b));
    }

    @Test
    void oneHundredDistinctIdsAreAcceptedAndOneHundredAndOneAreNot() {
        List<UUID> hundred = ids(100);
        assertThat(validator.validate(new QuestionRequest("q", hundred)).documentIds())
                .hasValueSatisfying(ids -> assertThat(ids).hasSize(100));

        List<UUID> hundredAndOne = ids(101);
        assertInvalid(
                new QuestionRequest("q", hundredAndOne),
                "documentIds",
                "documentIds must hold at most 100 distinct IDs");
    }

    @Test
    void duplicatesDoNotCountTowardsTheLimit() {
        List<UUID> withDuplicates = new ArrayList<>(ids(100));
        withDuplicates.addAll(withDuplicates.subList(0, 50));

        assertThat(validator.validate(new QuestionRequest("q", withDuplicates)).documentIds())
                .hasValueSatisfying(ids -> assertThat(ids).hasSize(100));
    }

    @Test
    void aNullEntryIsRejected() {
        assertInvalid(
                new QuestionRequest("q", Arrays.asList(UUID.randomUUID(), null)),
                "documentIds",
                "documentIds must not contain null entries");
    }

    @Test
    void theLimitIsConfigurableButMustBePositive() {
        assertInvalid(
                new QuestionRequest("q", ids(3)),
                "documentIds",
                "documentIds must hold at most 2 distinct IDs",
                new QuestionValidator(2));
        assertThatThrownBy(() -> new QuestionValidator(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectionsNeverCarryTheQuestionText() {
        String sentinel = "SENTINEL-Q-u2 ";
        assertThatThrownBy(() -> validator.validate(new QuestionRequest(sentinel.repeat(200), null)))
                .isInstanceOfSatisfying(InvalidQuestionException.class, e -> {
                    assertThat(e.getMessage()).doesNotContain("SENTINEL");
                    assertThat(e.detail()).hasValueSatisfying(d -> assertThat(d).doesNotContain("SENTINEL"));
                });
    }

    private void assertInvalid(QuestionRequest request, String field, String detail) {
        assertInvalid(request, field, detail, validator);
    }

    private static void assertInvalid(
            QuestionRequest request, String field, String detail, QuestionValidator questionValidator) {
        assertThatThrownBy(() -> questionValidator.validate(request))
                .isInstanceOfSatisfying(InvalidQuestionException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.INVALID_QUESTION);
                    assertThat(e.field()).isEqualTo(field);
                    assertThat(e.detail()).contains(detail);
                });
    }

    private static List<UUID> ids(int count) {
        List<UUID> ids = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ids.add(UUID.randomUUID());
        }
        return ids;
    }
}
