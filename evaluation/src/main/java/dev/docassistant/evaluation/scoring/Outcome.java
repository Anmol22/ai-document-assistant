package dev.docassistant.evaluation.scoring;

/** What happened to one case (entities.md, CaseResult.outcome). */
public enum Outcome {
    MATCHED,
    WRONG_CITATION,
    DECLINED,
    ANSWERED_UNANSWERABLE,
    ERROR
}
