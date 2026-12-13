package dev.docassistant.evaluation.scoring;

/** One citation of an answer: the cited document's id and the 1-based page. Nothing else is kept (BR22.4). */
public record Citation(String documentId, int page) {}
