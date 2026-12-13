package dev.docassistant.evaluation.scoring;

/** One of the three checks: its id, whether it passed, the measured value and the threshold, both as text. */
public record CheckResult(String id, boolean passed, String measured, String threshold) {}
