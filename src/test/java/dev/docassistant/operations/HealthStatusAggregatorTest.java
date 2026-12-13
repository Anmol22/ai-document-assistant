package dev.docassistant.operations;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class HealthStatusAggregatorTest {

    @ParameterizedTest
    @CsvSource({"UP, UP, UP, 200", "UP, DOWN, DEGRADED, 503", "DOWN, UP, DOWN, 503", "DOWN, DOWN, DOWN, 503"})
    void theFourRowTable(ComponentStatus db, ComponentStatus lmStudio, HealthStatus expected, int httpStatus) {
        HealthStatus overall = HealthStatusAggregator.aggregate(db, lmStudio);

        assertThat(overall).isEqualTo(expected);
        assertThat(HealthStatusAggregator.httpStatus(overall)).isEqualTo(httpStatus);
    }

    @Test
    void aMissingStatusCountsAsDownSoTheFunctionCannotFail() {
        assertThat(HealthStatusAggregator.aggregate(null, ComponentStatus.UP)).isEqualTo(HealthStatus.DOWN);
        assertThat(HealthStatusAggregator.aggregate(ComponentStatus.UP, null)).isEqualTo(HealthStatus.DEGRADED);
    }

    @Test
    void theReportCopiesOnlyTheThreeStatusesInContractOrder() {
        HealthReport report = HealthReport.of(ComponentStatus.UP, ComponentStatus.DOWN);

        assertThat(report.status()).isEqualTo(HealthStatus.DEGRADED);
        assertThat(report.components()).containsOnlyKeys("db", "lmStudio");
        assertThat(report.components().keySet()).containsExactly("db", "lmStudio");
        assertThat(report.components().get("db").status()).isEqualTo(ComponentStatus.UP);
        assertThat(report.components().get("lmStudio").status()).isEqualTo(ComponentStatus.DOWN);
    }
}
