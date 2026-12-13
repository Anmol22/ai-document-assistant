package dev.docassistant.evaluation.scoring;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Nearest-rank percentiles (BR23.2). Pure code, no I/O. Values are never rounded here. */
public final class Percentiles {

    private Percentiles() {}

    /** The value at rank {@code ceil(percent / 100 * n)} of the ascending values; the input is not changed. */
    public static double nearestRank(List<Double> values, int percent) {
        if (values.isEmpty()) {
            throw new IllegalArgumentException("no values");
        }
        if (percent < 1 || percent > 100) {
            throw new IllegalArgumentException("percent must be 1 to 100");
        }
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        // Integer arithmetic: ceil(percent * n / 100) without floating-point drift.
        int rank = (percent * sorted.size() + 99) / 100;
        return sorted.get(rank - 1);
    }

    public static LatencySummary summarize(List<Double> timings, double warmUpSeconds) {
        return new LatencySummary(
                timings.size(),
                nearestRank(timings, 95),
                nearestRank(timings, 50),
                nearestRank(timings, 100),
                warmUpSeconds);
    }
}
