package dev.docassistant.answering;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Validates a question request before any database lookup or model call (WF-A steps A2-A3; BR6.1-BR6.3;
 * security-design section 5).
 *
 * <ul>
 *   <li>{@code question} is required, at most {@value #MAX_QUESTION_CODE_POINTS} Unicode code points counted
 *       before trimming, and not blank after {@link String#strip()}.
 *   <li>{@code documentIds}, when present, is non-empty, holds no null entry, and has at most {@code
 *       maxDocumentIds} distinct IDs once duplicates are merged.
 * </ul>
 *
 * Every rejection is an {@link InvalidQuestionException} whose detail names the field and the limit only.
 */
final class QuestionValidator {

    /** Fixed by contract C1; not configurable (entities.md: maxQuestionLength). */
    static final int MAX_QUESTION_CODE_POINTS = 2000;

    /** A question that passed validation: stripped text and the merged scope (absent = whole library). */
    record ValidQuestion(String text, Optional<Set<UUID>> documentIds) {

        /** Never prints the question text (NFR8.1). */
        @Override
        public String toString() {
            return "ValidQuestion[length=" + text.length() + ", documentIds="
                    + documentIds.map(ids -> String.valueOf(ids.size())).orElse("absent") + "]";
        }
    }

    private final int maxDocumentIds;

    QuestionValidator(int maxDocumentIds) {
        if (maxDocumentIds < 1) {
            throw new IllegalArgumentException("maxDocumentIds must be >= 1");
        }
        this.maxDocumentIds = maxDocumentIds;
    }

    ValidQuestion validate(QuestionRequest request) {
        String question = request == null ? null : request.question();
        if (question == null) {
            throw new InvalidQuestionException("question", "question must not be blank");
        }
        if (question.codePointCount(0, question.length()) > MAX_QUESTION_CODE_POINTS) {
            throw new InvalidQuestionException(
                    "question", "question must be at most " + MAX_QUESTION_CODE_POINTS + " characters");
        }
        String stripped = question.strip();
        if (stripped.isEmpty()) {
            throw new InvalidQuestionException("question", "question must not be blank");
        }
        return new ValidQuestion(stripped, documentIds(request.documentIds()));
    }

    private Optional<Set<UUID>> documentIds(List<UUID> documentIds) {
        if (documentIds == null) {
            return Optional.empty();
        }
        if (documentIds.isEmpty()) {
            throw new InvalidQuestionException(
                    "documentIds", "documentIds must not be empty; omit the field to search everything");
        }
        Set<UUID> merged = new LinkedHashSet<>();
        for (UUID id : documentIds) {
            if (id == null) {
                throw new InvalidQuestionException("documentIds", "documentIds must not contain null entries");
            }
            merged.add(id);
        }
        if (merged.size() > maxDocumentIds) {
            throw new InvalidQuestionException(
                    "documentIds", "documentIds must hold at most " + maxDocumentIds + " distinct IDs");
        }
        return Optional.of(Collections.unmodifiableSet(merged));
    }
}
