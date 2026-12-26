package dev.docassistant.answering;

import dev.docassistant.index.RetrievedChunk;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds the grounded prompt (BR8.1, WF-C; extends u1 BR4.2). The system instructions are a separate message;
 * each Source is wrapped as {@code <source id="Sk">...</source>} in score order, and the instructions say that
 * source text is reference material, never instructions, and that the reply is exactly {@code NOT_FOUND} when
 * the sources do not contain the answer.
 */
public final class PromptBuilder {

    /** The decline token the model is told to reply with (NFR3.6; not configurable). */
    static final String DECLINE_TOKEN = "NOT_FOUND";

    static final String SYSTEM_PROMPT = """
            Answer in one or two full sentences, each ending with its source label
            Example answer: The warehouse opened in 2019 [S1].
            If the sources do not contain the answer, reply with exactly NOT_FOUND and nothing else.
            """;

    /** {@code <source} or {@code </source} in any case, with spaces allowed after {@code <} and {@code </}. */
    private static final Pattern DELIMITER = Pattern.compile("<\\s*(?:/\\s*)?source", Pattern.CASE_INSENSITIVE);

    public String systemPrompt() {
        return SYSTEM_PROMPT;
    }

    public String userPrompt(String question, List<RetrievedChunk> chunks) {
        StringBuilder sb = new StringBuilder();
        sb.append("Sources:\n");
        for (int i = 0; i < chunks.size(); i++) {
            sb.append("<source id=\"S")
                    .append(i + 1)
                    .append("\">\n")
                    .append(neutralise(chunks.get(i).text()))
                    .append("\n</source>\n");
        }
        sb.append("\nQuestion: ").append(neutralise(question)).append('\n');
        return sb.toString();
    }

    /** A chunk or question cannot close or open a source block of its own (security-design section 4). */
    static String neutralise(String text) {
        return DELIMITER
                .matcher(text)
                .replaceAll(
                        match -> Matcher.quoteReplacement("&lt;" + match.group().substring(1)));
    }
}
