package dev.docassistant.answering;

import java.util.List;

/** The {@code AnswerResponse} schema of contract C1. Citations never carry a score (BR4.5). */
public record AnswerResponse(boolean answered, String answer, List<Citation> citations) {

    static AnswerResponse from(Answer answer) {
        return new AnswerResponse(answer.answered(), answer.answer(), answer.citations());
    }

    /** Never prints the answer text (NFR8.1). */
    @Override
    public String toString() {
        return "AnswerResponse[answered=" + answered + ", citations=" + citations.size() + "]";
    }
}
