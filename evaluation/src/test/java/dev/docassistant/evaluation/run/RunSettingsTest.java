package dev.docassistant.evaluation.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.docassistant.evaluation.CouldNotRunException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

class RunSettingsTest {

    private static final String KEY = "sentinel-key-4b8e";

    private static Map<String, String> env(String... pairs) {
        Map<String, String> map = new HashMap<>();
        map.put("API_KEY", KEY);
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return map;
    }

    @Test
    void defaultsApplyWhenOnlyTheKeyIsSet() {
        RunSettings settings = RunSettings.fromEnvironment(env());

        assertThat(settings.baseUrl()).isEqualTo("http://127.0.0.1:8080");
        assertThat(settings.readyTimeout()).isEqualTo(Duration.ofSeconds(600));
        assertThat(settings.questionTimeout()).isEqualTo(Duration.ofSeconds(90));
    }

    @Test
    void everySettingCanBeOverriddenAndTheKeyIsTrimmed() {
        RunSettings settings = RunSettings.fromEnvironment(env(
                "API_KEY",
                "  " + KEY + " ",
                "BASE_URL",
                "https://docs.example.org:9443/",
                "READY_TIMEOUT",
                "45",
                "QUESTION_TIMEOUT",
                " 25 "));

        assertThat(settings.baseUrl()).isEqualTo("https://docs.example.org:9443");
        assertThat(settings.readyTimeoutSeconds()).isEqualTo(45);
        assertThat(settings.questionTimeoutSeconds()).isEqualTo(25);
        assertThat(settings.apiKey().toString()).doesNotContain(KEY);
        assertThat(settings.toString()).doesNotContain(KEY).contains("****");
    }

    @Test
    void blankDurationsFallBackToTheDefaults() {
        RunSettings settings =
                RunSettings.fromEnvironment(env("READY_TIMEOUT", " ", "QUESTION_TIMEOUT", "", "BASE_URL", " "));

        assertThat(settings.readyTimeoutSeconds()).isEqualTo(600);
        assertThat(settings.questionTimeoutSeconds()).isEqualTo(90);
        assertThat(settings.baseUrl()).isEqualTo("http://127.0.0.1:8080");
    }

    @Test
    void aMissingOrBlankKeyStopsTheRunNamingTheSetting() {
        Map<String, String> missing = new HashMap<>();
        assertThatThrownBy(() -> RunSettings.fromEnvironment(missing))
                .isInstanceOf(CouldNotRunException.class)
                .hasMessage("API_KEY is not set");
        assertThatThrownBy(() -> RunSettings.fromEnvironment(env("API_KEY", "   ")))
                .isInstanceOf(CouldNotRunException.class)
                .hasMessage("API_KEY is not set");
    }

    @Test
    void aBadDurationOrOneBelowItsMinimumStopsTheRunWithoutShowingTheValue() {
        for (String bad : new String[] {"abc", "-5", "1.5", "29", "0", "9999999", "30s"}) {
            assertThatThrownBy(() -> RunSettings.fromEnvironment(env("READY_TIMEOUT", bad)))
                    .as(bad)
                    .isInstanceOf(CouldNotRunException.class)
                    .hasMessage("READY_TIMEOUT must be a whole number of seconds, at least 30");
        }
        for (String bad : new String[] {"19", "x", "-1"}) {
            assertThatThrownBy(() -> RunSettings.fromEnvironment(env("QUESTION_TIMEOUT", bad)))
                    .as(bad)
                    .isInstanceOf(CouldNotRunException.class)
                    .hasMessage("QUESTION_TIMEOUT must be a whole number of seconds, at least 20");
        }
        assertThat(RunSettings.fromEnvironment(env("READY_TIMEOUT", "30", "QUESTION_TIMEOUT", "20"))
                        .readyTimeoutSeconds())
                .isEqualTo(30);
    }

    @Test
    void aMalformedBaseAddressStopsTheRunWithoutShowingIt() {
        assertThatThrownBy(() -> RunSettings.fromEnvironment(env("BASE_URL", "ftp://secret-host")))
                .isInstanceOf(CouldNotRunException.class)
                .hasMessage("BASE_URL is not a valid http or https address");
    }

    @Test
    void theRunTagIsEightHexCharactersAndRequestIdsStayInForm() {
        String tag = RunTag.random();

        assertThat(tag).matches("[0-9a-f]{8}");
        assertThat(RunTag.random()).isNotEqualTo(tag);
        assertThat(RunTag.random(new Random(1))).isEqualTo(RunTag.random(new Random(1)));
        assertThat(RunTag.requestId(tag, "E07"))
                .isEqualTo("eval-" + tag + "-E07")
                .matches("[A-Za-z0-9-]{1,24}");
        assertThat(RunTag.requestId(tag, "warmup")).hasSizeLessThanOrEqualTo(24);
        assertThat(RunTag.requestId(tag, "del4")).matches("[A-Za-z0-9-]{1,24}");
    }

    @Test
    void exitStatusesAreZeroOneAndTwo() {
        assertThat(ExitStatus.PASS.code()).isZero();
        assertThat(ExitStatus.FAIL.code()).isEqualTo(1);
        assertThat(ExitStatus.COULD_NOT_RUN.code()).isEqualTo(2);
    }
}
