package dev.docassistant.evaluation.scoring;

import java.util.List;

/** The part of an answer the run reads: whether it answered, and the citations. All other fields are dropped. */
public record AnswerView(boolean answered, List<Citation> citations) {

    public AnswerView {
        citations = List.copyOf(citations);
    }
}
