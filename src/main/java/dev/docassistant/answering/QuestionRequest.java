package dev.docassistant.answering;

import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.UUID;

/**
 * The {@code QuestionRequest} schema of contract C1. {@code documentIds} is the optional scope: absent means
 * every ready document. The length limit (2,000 code points) and the {@code documentIds} rules are checked by
 * {@link QuestionValidator}, because bean validation counts UTF-16 units, not code points.
 */
public record QuestionRequest(@NotBlank String question, List<UUID> documentIds) {

    /** Never prints the question text (NFR8.1). */
    @Override
    public String toString() {
        return "QuestionRequest[length=" + (question == null ? 0 : question.length()) + ", documentIds="
                + (documentIds == null ? "absent" : String.valueOf(documentIds.size())) + "]";
    }
}
