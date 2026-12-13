package dev.docassistant.evaluation.scoring;

import java.util.List;

/**
 * What happened to one case. It holds no answer text, no excerpt and no question text (entities.md).
 *
 * @param expectedFileName the expected sample for an answerable case, otherwise {@code null}
 * @param expectedPage the expected page for an answerable case, otherwise 0
 * @param cited the citations of the answer, empty unless the answer carried some
 * @param errorCode the stable code of a failed call, otherwise {@code null}
 * @param requestId the response request id of a failed call, when there was one, otherwise {@code null}
 */
public record CaseResult(
        String caseId,
        boolean answerable,
        String expectedFileName,
        int expectedPage,
        Outcome outcome,
        double seconds,
        List<Citation> cited,
        String errorCode,
        String requestId) {

    public CaseResult {
        cited = List.copyOf(cited);
    }
}
