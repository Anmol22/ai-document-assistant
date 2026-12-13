package dev.docassistant.evaluation.cases;

/**
 * One question of the committed evaluation set (entities.md, EvaluationCase).
 *
 * @param expectedFileName the sample that holds the answer; {@code null} for an unanswerable case
 * @param expectedPage the 1-based page that holds the answer; {@code null} for an unanswerable case
 * @param factPhrase an authored phrase that decides the case offline (BR20.3)
 */
public record EvaluationCase(
        String id,
        String question,
        boolean answerable,
        String expectedFileName,
        Integer expectedPage,
        String factPhrase) {}
