package dev.docassistant.evaluation.scoring;

/** The speed figures of one run over the timed questions (entities.md, LatencySummary). */
public record LatencySummary(int count, double p95, double median, double max, double warmUp) {}
