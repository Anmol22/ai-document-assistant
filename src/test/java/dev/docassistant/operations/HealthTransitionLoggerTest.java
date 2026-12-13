package dev.docassistant.operations;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class HealthTransitionLoggerTest {

    private final HealthTransitionLogger logger = new HealthTransitionLogger();

    @Test
    void theFirstResultIsLoggedOnceAndASteadyStatusLogsNothingMore(CapturedOutput output) {
        for (int i = 0; i < 20; i++) {
            logger.observe("db", ComponentStatus.UP);
        }

        assertThat(count(output, "health.changed component=db status=UP")).isEqualTo(1);
        assertThat(count(output, "health.changed")).isEqualTo(1);
    }

    @Test
    void aChangeIsLoggedOncePerChangeByComponentName(CapturedOutput output) {
        logger.observe("lmStudio", ComponentStatus.UP);
        logger.observe("lmStudio", ComponentStatus.DOWN);
        logger.observe("lmStudio", ComponentStatus.DOWN);
        logger.observe("lmStudio", ComponentStatus.UP);

        assertThat(output.getAll())
                .containsSubsequence(
                        "health.changed component=lmStudio status=UP",
                        "health.changed component=lmStudio status=DOWN",
                        "health.changed component=lmStudio status=UP");
        assertThat(count(output, "health.changed")).isEqualTo(3);
    }

    @Test
    void componentsAreTrackedSeparately(CapturedOutput output) {
        logger.observe("db", ComponentStatus.UP);
        logger.observe("lmStudio", ComponentStatus.DOWN);
        logger.observe("db", ComponentStatus.UP);
        logger.observe("lmStudio", ComponentStatus.DOWN);

        assertThat(output.getAll())
                .contains("health.changed component=db status=UP")
                .contains("health.changed component=lmStudio status=DOWN");
        assertThat(count(output, "health.changed")).isEqualTo(2);
    }

    private static int count(CapturedOutput output, String text) {
        String all = output.getAll();
        int count = 0;
        for (int at = all.indexOf(text); at >= 0; at = all.indexOf(text, at + text.length())) {
            count++;
        }
        return count;
    }
}
