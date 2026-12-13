package dev.docassistant.evaluation.scoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Nearest-rank percentiles (BR23.2, NFR1.15). Written before the code (NFR9.3). */
class PercentilesTest {

    private static List<Double> oneToTwentyFive() {
        List<Double> values = new ArrayList<>();
        for (int i = 1; i <= 25; i++) {
            values.add((double) i);
        }
        return values;
    }

    @Test
    void twentyFiveKnownValuesGiveThe24thThe13thAndThe25th() {
        LatencySummary summary = Percentiles.summarize(oneToTwentyFive(), 31.2);

        assertThat(summary.p95()).isEqualTo(24.0);
        assertThat(summary.median()).isEqualTo(13.0);
        assertThat(summary.max()).isEqualTo(25.0);
        assertThat(summary.count()).isEqualTo(25);
        assertThat(summary.warmUp()).isEqualTo(31.2);
    }

    @Test
    void unsortedInputGivesTheSameFiguresAndIsNotChanged() {
        List<Double> shuffled = oneToTwentyFive();
        Collections.shuffle(shuffled, new Random(7));
        List<Double> before = List.copyOf(shuffled);

        LatencySummary summary = Percentiles.summarize(shuffled, 0);

        assertThat(summary.p95()).isEqualTo(24.0);
        assertThat(summary.median()).isEqualTo(13.0);
        assertThat(summary.max()).isEqualTo(25.0);
        assertThat(shuffled).isEqualTo(before);
    }

    @Test
    void tiesAreHandledByRank() {
        List<Double> values = new ArrayList<>(Collections.nCopies(24, 2.0));
        values.add(9.0);

        // The 24th of 25 sorted values is still 2.0: only the slowest call is above it.
        assertThat(Percentiles.nearestRank(values, 95)).isEqualTo(2.0);
        assertThat(Percentiles.nearestRank(values, 100)).isEqualTo(9.0);
        assertThat(Percentiles.nearestRank(values, 50)).isEqualTo(2.0);
    }

    @Test
    void theSecondSlowestCallDecidesP95() {
        List<Double> values = new ArrayList<>(Collections.nCopies(23, 5.0));
        values.add(20.0);
        values.add(40.0);

        assertThat(Percentiles.nearestRank(values, 95)).isEqualTo(20.0);
    }

    @Test
    void aValueOf15Point004IsKeptUnroundedAndIsNotWithin15() {
        List<Double> values = new ArrayList<>(Collections.nCopies(23, 1.0));
        values.add(15.004);
        values.add(16.0);

        double p95 = Percentiles.summarize(values, 0).p95();

        assertThat(p95).isEqualTo(15.004);
        assertThat(p95 <= 15.0).isFalse();
        assertThat(String.format("%.2f", p95)).isEqualTo("15.00");
    }

    @Test
    void aSingleValueIsEveryPercentile() {
        assertThat(Percentiles.nearestRank(List.of(4.5), 95)).isEqualTo(4.5);
        assertThat(Percentiles.nearestRank(List.of(4.5), 50)).isEqualTo(4.5);
    }

    @Test
    void anEmptyListIsRejected() {
        assertThatThrownBy(() -> Percentiles.nearestRank(List.of(), 95)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Percentiles.summarize(List.of(), 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aPercentOutsideOneToHundredIsRejected() {
        assertThatThrownBy(() -> Percentiles.nearestRank(List.of(1.0), 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Percentiles.nearestRank(List.of(1.0), 101))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
