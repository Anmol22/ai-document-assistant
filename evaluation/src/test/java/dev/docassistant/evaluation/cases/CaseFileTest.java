package dev.docassistant.evaluation.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class CaseFileTest {

    /** A question text that must never appear in an error message. */
    private static final String SECRET = "SECRET-QUESTION-TEXT";

    private static final Map<String, Integer> PAGES = Map.of("a.pdf", 5, "b.pdf", 6);

    private static Map<String, Object> caseMap(String id, boolean answerable) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", id);
        map.put("question", SECRET + " " + id);
        map.put("answerable", answerable);
        if (answerable) {
            map.put("expectedFile", "a.pdf");
            map.put("expectedPage", 2);
        }
        map.put("factPhrase", "phrase " + id);
        return map;
    }

    /** A valid set of 20 + 5 cases; the mutator changes the case with the given id before the file is built. */
    private static CaseFile build(String mutateId, Consumer<Map<String, Object>> mutator, String warmUp) {
        List<Map<String, Object>> cases = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            cases.add(caseMap(String.format("E%02d", i), true));
        }
        for (int i = 1; i <= 5; i++) {
            cases.add(caseMap(String.format("U%02d", i), false));
        }
        for (Map<String, Object> c : cases) {
            if (c.get("id").equals(mutateId)) {
                mutator.accept(c);
            }
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("warmUp", Map.of("question", warmUp));
        root.put("cases", cases);
        String json = JsonMapper.builder().build().writeValueAsString(root);
        return CaseFile.parse(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    }

    private static CaseFile valid() {
        return build("none", c -> {}, "Warm up question?");
    }

    private static void assertRejected(CaseFile file, String expectedId, String conditionWord) {
        assertThatThrownBy(() -> file.validate(PAGES))
                .isInstanceOf(DataSetException.class)
                .hasMessageContaining(expectedId)
                .hasMessageContaining(conditionWord)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(SECRET));
    }

    @Test
    void aWellFormedSetIsAccepted() {
        CaseFile file = valid();

        file.validate(PAGES);

        assertThat(file.cases()).hasSize(25);
        assertThat(file.warmUp().question()).isEqualTo("Warm up question?");
    }

    @Test
    void aSetWithTheWrongCountsIsRejected() {
        CaseFile file = build("E20", c -> c.put("answerable", false), "Warm up?");
        // E20 is now unanswerable but still names a sample, so the per-case rule fires first.
        assertRejected(file, "E20", "unanswerable");

        CaseFile counts = build(
                "E20",
                c -> {
                    c.put("answerable", false);
                    c.remove("expectedFile");
                    c.remove("expectedPage");
                },
                "Warm up?");
        assertThatThrownBy(() -> counts.validate(PAGES))
                .isInstanceOf(DataSetException.class)
                .hasMessageContaining("exactly 20 answerable and 5 unanswerable")
                .hasMessageContaining("19 and 6");
    }

    @Test
    void twoCasesWithTheSameIdAreRejected() {
        assertRejected(build("E02", c -> c.put("id", "E01"), "Warm up?"), "E01", "used twice");
    }

    @Test
    void aBlankQuestionIsRejected() {
        assertRejected(build("E03", c -> c.put("question", "   "), "Warm up?"), "E03", "blank");
    }

    @Test
    void aQuestionOver2000CharactersIsRejectedWithoutItsText() {
        assertRejected(
                build("E04", c -> c.put("question", SECRET + "x".repeat(2000)), "Warm up?"), "E04", "longer than 2000");
    }

    @Test
    void anAnswerableCaseWithoutAnExpectedSampleOrPageIsRejected() {
        assertRejected(build("E05", c -> c.remove("expectedFile"), "Warm up?"), "E05", "expected sample");
        assertRejected(build("E06", c -> c.remove("expectedPage"), "Warm up?"), "E06", "expected page");
    }

    @Test
    void anExpectedSampleOutsideTheSetIsRejected() {
        assertRejected(build("E07", c -> c.put("expectedFile", "zzz.pdf"), "Warm up?"), "E07", "not in the sample set");
    }

    @Test
    void anExpectedPageOutsideTheSampleIsRejected() {
        assertRejected(build("E08", c -> c.put("expectedPage", 0), "Warm up?"), "E08", "outside the sample");
        assertRejected(build("E09", c -> c.put("expectedPage", 6), "Warm up?"), "E09", "outside the sample");
    }

    @Test
    void anUnanswerableCaseThatNamesASampleIsRejected() {
        assertRejected(build("U01", c -> c.put("expectedFile", "a.pdf"), "Warm up?"), "U01", "must not name");
        assertRejected(build("U02", c -> c.put("expectedPage", 1), "Warm up?"), "U02", "must not name");
    }

    @Test
    void aMissingFactPhraseIsRejected() {
        assertRejected(build("E10", c -> c.remove("factPhrase"), "Warm up?"), "E10", "fact phrase");
    }

    @Test
    void theWarmUpIsCheckedWithTheSameLimits() {
        assertThatThrownBy(() -> build("none", c -> {}, " ").validate(PAGES))
                .isInstanceOf(DataSetException.class)
                .hasMessageContaining("warm-up question")
                .hasMessageContaining("blank");
        assertThatThrownBy(() -> build("none", c -> {}, "w".repeat(2001)).validate(PAGES))
                .isInstanceOf(DataSetException.class)
                .hasMessageContaining("warm-up question")
                .hasMessageContaining("longer than 2000");
    }

    @Test
    void aFileThatIsNotJsonOrHasTheWrongShapeIsRejected() {
        assertThatThrownBy(() -> CaseFile.parse(stream("{ not json")))
                .isInstanceOf(DataSetException.class)
                .hasMessageContaining("not valid JSON");
        assertThatThrownBy(() -> CaseFile.parse(stream("{\"warmUp\":{}}")))
                .isInstanceOf(DataSetException.class)
                .hasMessageContaining("no 'cases' list");
        assertThatThrownBy(() -> CaseFile.parse(stream("{\"cases\":[{\"id\":\"E01\",\"answerable\":\"yes\"}]}")))
                .isInstanceOf(DataSetException.class)
                .hasMessageContaining("E01");
        assertThatThrownBy(() -> CaseFile.parse(
                        stream("{\"cases\":[{\"id\":\"E01\",\"answerable\":true,\"expectedPage\":\"3\"}]}")))
                .isInstanceOf(DataSetException.class)
                .hasMessageContaining("expectedPage");
    }

    @Test
    void aCaseWithoutAnIdIsRejected() {
        CaseFile file = CaseFile.parse(stream("{\"cases\":[{\"answerable\":false,\"question\":\"q\"}]}"));

        assertThatThrownBy(() -> file.validate(PAGES))
                .isInstanceOf(DataSetException.class)
                .hasMessageContaining("no id");
    }

    private static ByteArrayInputStream stream(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }
}
