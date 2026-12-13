package dev.docassistant.evaluation.scoring;

import java.util.Optional;

/** Classifies a response by BR22.2 and BR22.3. Pure code, no I/O. */
public class CitationScorer {

    /**
     * Scores one case.
     *
     * @param answerable whether the case has an expected document and page
     * @param expectedDocumentId the id of the expected sample in this run (ignored when not answerable)
     * @param expectedPage the expected 1-based page (ignored when not answerable)
     * @param answer the parsed answer, or empty when the call failed, timed out or could not be read
     */
    public Outcome score(boolean answerable, String expectedDocumentId, int expectedPage, Optional<AnswerView> answer) {
        if (answer.isEmpty()) {
            return Outcome.ERROR;
        }
        AnswerView view = answer.get();
        if (!view.answered()) {
            return Outcome.DECLINED;
        }
        if (!answerable) {
            return Outcome.ANSWERED_UNANSWERABLE;
        }
        boolean hit = false;
        for (Citation citation : view.citations()) {
            if (!citation.documentId().equals(expectedDocumentId)) {
                return Outcome.WRONG_CITATION;
            }
            if (citation.page() == expectedPage) {
                hit = true;
            }
        }
        return hit ? Outcome.MATCHED : Outcome.WRONG_CITATION;
    }
}
