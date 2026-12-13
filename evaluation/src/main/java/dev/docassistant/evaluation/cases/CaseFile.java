package dev.docassistant.evaluation.cases;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The committed case file: 20 answerable and 5 unanswerable cases and one warm-up question (BR20.1). */
public record CaseFile(WarmUpQuestion warmUp, List<EvaluationCase> cases) {

    public static final int ANSWERABLE_CASES = 20;
    public static final int UNANSWERABLE_CASES = 5;
    public static final int MAX_QUESTION_LENGTH = 2000;
    public static final String COMMITTED_LOCATION = "/evaluation/cases.json";

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    public CaseFile {
        cases = List.copyOf(cases);
    }

    /** Reads the case file committed in the module's resources. */
    public static CaseFile loadCommitted() {
        try (InputStream in = CaseFile.class.getResourceAsStream(COMMITTED_LOCATION)) {
            if (in == null) {
                throw new DataSetException("the case file " + COMMITTED_LOCATION + " is missing");
            }
            return parse(in);
        } catch (IOException e) {
            throw new DataSetException("the case file could not be read");
        }
    }

    /** Reads a case file. Only the shape is checked here; {@link #validate(Map)} checks BR20.1. */
    public static CaseFile parse(InputStream in) {
        JsonNode root;
        try {
            root = MAPPER.readTree(in);
        } catch (JacksonException e) {
            throw new DataSetException("the case file is not valid JSON");
        }
        if (root == null || !root.isObject() || !root.path("cases").isArray()) {
            throw new DataSetException("the case file has no 'cases' list");
        }
        JsonNode warm = root.path("warmUp");
        WarmUpQuestion warmUp = new WarmUpQuestion(
                warm.path("question").isString() ? warm.path("question").stringValue() : null);
        List<EvaluationCase> cases = new ArrayList<>();
        int index = 0;
        for (JsonNode node : root.path("cases")) {
            index++;
            String id = text(node, "id");
            String label = id == null || id.isBlank() ? "#" + index : id;
            if (!node.path("answerable").isBoolean()) {
                throw new DataSetException("case " + label + ": 'answerable' must be true or false");
            }
            JsonNode page = node.path("expectedPage");
            if (!page.isMissingNode() && !page.isNull() && !page.isInt()) {
                throw new DataSetException("case " + label + ": 'expectedPage' must be a whole number");
            }
            cases.add(new EvaluationCase(
                    id,
                    text(node, "question"),
                    node.path("answerable").booleanValue(),
                    text(node, "expectedFile"),
                    page.isInt() ? page.intValue() : null,
                    text(node, "factPhrase")));
        }
        return new CaseFile(warmUp, cases);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.stringValue() : null;
    }

    /**
     * Checks BR20.1 and validates the warm-up question with the same limits as a case. Throws a
     * {@link DataSetException} naming the case id and the broken condition, never the question text.
     *
     * @param pageCounts the page count of every sample, by file name
     */
    public void validate(Map<String, Integer> pageCounts) {
        Set<String> ids = new HashSet<>();
        int answerable = 0;
        int unanswerable = 0;
        for (EvaluationCase c : cases) {
            String id = c.id();
            if (id == null || id.isBlank()) {
                throw new DataSetException("a case has no id");
            }
            if (!ids.add(id)) {
                throw new DataSetException("case " + id + ": the id is used twice");
            }
            checkQuestion("case " + id, c.question());
            if (c.factPhrase() == null || c.factPhrase().isBlank()) {
                throw new DataSetException("case " + id + ": the fact phrase is missing");
            }
            if (c.answerable()) {
                answerable++;
                if (c.expectedFileName() == null || c.expectedFileName().isBlank()) {
                    throw new DataSetException("case " + id + ": an answerable case needs an expected sample");
                }
                if (c.expectedPage() == null) {
                    throw new DataSetException("case " + id + ": an answerable case needs an expected page");
                }
                Integer count = pageCounts.get(c.expectedFileName());
                if (count == null) {
                    throw new DataSetException("case " + id + ": the expected sample is not in the sample set");
                }
                if (c.expectedPage() < 1 || c.expectedPage() > count) {
                    throw new DataSetException(
                            "case " + id + ": the expected page is outside the sample (1 to " + count + ")");
                }
            } else {
                unanswerable++;
                if (c.expectedFileName() != null || c.expectedPage() != null) {
                    throw new DataSetException(
                            "case " + id + ": an unanswerable case must not name an expected sample or page");
                }
            }
        }
        if (answerable != ANSWERABLE_CASES || unanswerable != UNANSWERABLE_CASES) {
            throw new DataSetException("the set must hold exactly " + ANSWERABLE_CASES + " answerable and "
                    + UNANSWERABLE_CASES + " unanswerable cases (found " + answerable + " and " + unanswerable + ")");
        }
        checkQuestion("warm-up question", warmUp.question());
    }

    private static void checkQuestion(String label, String question) {
        if (question == null || question.isBlank()) {
            throw new DataSetException(label + ": the question is blank");
        }
        if (question.length() > MAX_QUESTION_LENGTH) {
            throw new DataSetException(label + ": the question is longer than " + MAX_QUESTION_LENGTH + " characters");
        }
    }
}
