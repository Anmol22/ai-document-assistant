package dev.docassistant.evaluation.run;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** NFR12.22: a failure at any step still cleans up, prints class and step only, and exits 2. */
class TopLevelGuardTest {

    private static final String SECRET = "SECRET-EXCEPTION-MESSAGE";

    static List<String> steps() {
        return TopLevelGuard.STEPS;
    }

    @ParameterizedTest(name = "failure at step {0}")
    @MethodSource("steps")
    void aFailureAtAnyStepCleansUpPrintsOneSafeLineAndExitsTwo(String failingStep) {
        try (RunFixture fixture = new RunFixture()) {
            fixture.fake.preload("owner-notes.pdf", "ready");

            ExitStatus status = fixture.run(fixture.env(), fixture.data, step -> {
                if (step.equals(failingStep)) {
                    throw new IllegalStateException(SECRET + " " + RunFixture.KEY);
                }
            });

            assertThat(status).isEqualTo(ExitStatus.COULD_NOT_RUN);
            String output = fixture.output();
            assertThat(output)
                    .contains("evaluation: unexpected IllegalStateException during step '" + failingStep + "'")
                    .doesNotContain(SECRET)
                    .doesNotContain(RunFixture.KEY)
                    .doesNotContain("\tat ")
                    .doesNotContain("verdict:");
            assertThat(output.lines().filter(l -> l.startsWith("evaluation:"))).hasSize(1);
            // Whatever was uploaded is deleted; the owner's own document is never touched.
            assertThat(fixture.fake.documents()).extracting(d -> d.name).containsExactly("owner-notes.pdf");
            if (!List.of("settings", "cases", "samples", "preflight", "library").contains(failingStep)) {
                assertThat(fixture.fake.deleted).hasSize(4);
                assertThat(output).contains("library: deleted 4 uploaded sample(s)");
            }
        }
    }

    @Test
    void anErrorThatIsNotAnExceptionIsAlsoCaught() {
        try (RunFixture fixture = new RunFixture()) {
            ExitStatus status = fixture.run(fixture.env(), fixture.data, step -> {
                if (step.equals("questions")) {
                    throw new StackOverflowError();
                }
            });

            assertThat(status).isEqualTo(ExitStatus.COULD_NOT_RUN);
            assertThat(fixture.output()).contains("unexpected StackOverflowError during step 'questions'");
            assertThat(fixture.fake.documents()).isEmpty();
        }
    }

    @Test
    void aFailureThatHappensAfterTheQuestionsPrintsNoVerdict() {
        try (RunFixture fixture = new RunFixture()) {
            ExitStatus status = fixture.run(fixture.env(), fixture.data, step -> {
                if (step.equals("verdict")) {
                    throw new IllegalArgumentException(SECRET);
                }
            });

            assertThat(status).isEqualTo(ExitStatus.COULD_NOT_RUN);
            assertThat(fixture.output()).doesNotContain("verdict:").doesNotContain(SECRET);
        }
    }

    @Test
    void theProductionGuardReadsTheEnvironmentAndStopsOnAMissingKey() {
        java.io.ByteArrayOutputStream captured = new java.io.ByteArrayOutputStream();
        java.io.PrintStream out = new java.io.PrintStream(captured, true, java.nio.charset.StandardCharsets.UTF_8);

        ExitStatus status = TopLevelGuard.production(java.util.Map.of()).run(out);

        assertThat(status).isEqualTo(ExitStatus.COULD_NOT_RUN);
        assertThat(captured.toString(java.nio.charset.StandardCharsets.UTF_8)).contains("API_KEY is not set");
    }
}
