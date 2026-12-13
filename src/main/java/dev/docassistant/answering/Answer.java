package dev.docassistant.answering;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * The result of a question: the answer text and its citations (never a score, BR4.5). {@code outcome}
 * and {@code reason} are internal: they are logged, never serialised (functional-spec "Outcome model").
 */
public record Answer(Outcome outcome, Reason reason, String answer, List<Citation> citations) {

    /** The fixed not-found message when the documents do not answer the question (FR4.11). */
    public static final String NOT_IN_DOCUMENTS_MESSAGE = "The documents do not contain an answer to this question.";

    /** The fixed message when no document in scope is ready to search (FR4.12). */
    public static final String NO_SEARCHABLE_MESSAGE =
            "No documents are ready to search yet. Upload a PDF or wait until processing finishes.";

    /** What happened to the question (entities.md: Answer.outcome). */
    public enum Outcome {
        ANSWERED,
        NOT_IN_DOCUMENTS,
        NO_SEARCHABLE_DOCUMENTS
    }

    /** Why a question was not answered; {@link #NONE} when it was (observability-design section 1). */
    public enum Reason {
        NONE,
        BELOW_THRESHOLD,
        DECLINED,
        NO_VALID_LABEL,
        BLANK_REPLY,
        TRUNCATED,
        NO_SEARCHABLE_DOCUMENTS;

        /** The value written to the {@code reason} log field. */
        public String logValue() {
            return this == NONE ? "-" : name().toLowerCase(Locale.ROOT);
        }
    }

    public Answer {
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(answer, "answer");
        citations = List.copyOf(citations);
        if (outcome == Outcome.ANSWERED && (citations.isEmpty() || reason != Reason.NONE)) {
            throw new IllegalArgumentException("an answered question carries at least one citation and no reason");
        }
        if (outcome != Outcome.ANSWERED && (!citations.isEmpty() || reason == Reason.NONE)) {
            throw new IllegalArgumentException("a not-found answer carries a reason and no citations");
        }
    }

    /** An answer with at least one citation. */
    public static Answer answered(String text, List<Citation> citations) {
        return new Answer(Outcome.ANSWERED, Reason.NONE, text, citations);
    }

    /** The fixed not-in-documents answer (BR8.7): no model text, no citations. */
    public static Answer notInDocuments(Reason reason) {
        return new Answer(Outcome.NOT_IN_DOCUMENTS, reason, NOT_IN_DOCUMENTS_MESSAGE, List.of());
    }

    /** The fixed no-searchable-documents answer (BR7.3). */
    public static Answer noSearchableDocuments() {
        return new Answer(
                Outcome.NO_SEARCHABLE_DOCUMENTS, Reason.NO_SEARCHABLE_DOCUMENTS, NO_SEARCHABLE_MESSAGE, List.of());
    }

    /** True only for {@link Outcome#ANSWERED} (contract C1 {@code answered}). */
    public boolean answered() {
        return outcome == Outcome.ANSWERED;
    }

    /** Never prints the answer text (NFR8.1). */
    @Override
    public String toString() {
        return "Answer[outcome=" + outcome + ", reason=" + reason + ", citations=" + citations.size() + "]";
    }
}
