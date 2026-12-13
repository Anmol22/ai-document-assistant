package dev.docassistant.evaluation.run;

import static org.assertj.core.api.Assertions.assertThat;

import dev.docassistant.evaluation.cases.CaseFile;
import dev.docassistant.evaluation.cases.EvaluationCase;
import dev.docassistant.evaluation.testing.FakeLibraryService;
import dev.docassistant.evaluation.testing.FakeServer;
import dev.docassistant.evaluation.testing.ScriptedService.Mode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The whole program against the fake service (BR24.4 to BR24.6, NFR1, NFR3, NFR4, NFR8.22). */
class EvaluationRunTest {

    private static List<String> caseLines(String output) {
        return output.lines().filter(line -> line.matches("^[EU]\\d\\d .*")).toList();
    }

    private static void assertNoSecrets(RunFixture fixture) {
        assertThat(fixture.output()).doesNotContain(RunFixture.KEY).doesNotContain(fixture.service.marker);
    }

    private static void assertLibraryLeftAsFound(RunFixture fixture, String... expectedNames) {
        assertThat(fixture.fake.documents()).extracting(d -> d.name).containsExactlyInAnyOrder(expectedNames);
    }

    @Test
    void aPassingSetExitsZeroPrintsTheReportAndLeavesTheLibraryAsFound() {
        try (RunFixture fixture = new RunFixture()) {
            fixture.fake.preload("owner-notes.pdf", "ready");

            ExitStatus status = fixture.run(fixture.env());

            assertThat(status).isEqualTo(ExitStatus.PASS);
            String output = fixture.output();
            assertThat(caseLines(output)).hasSize(25);
            assertThat(output)
                    .contains("verdict: PASS")
                    .contains("warm-up (excluded): 2.00 s")
                    .contains("latency  p95 2.00 s   median 2.00 s   max 2.00 s   (25 timed)")
                    .contains("NFR1")
                    .contains("NFR3")
                    .contains("NFR4")
                    .contains("library: deleted 4 uploaded sample(s); left 0 reused");
            assertThat(caseLines(output).get(0))
                    .contains("E01")
                    .contains("MATCHED")
                    .contains("community-garden-handbook.pdf p2");
            assertNoSecrets(fixture);
            assertLibraryLeftAsFound(fixture, "owner-notes.pdf");
        }
    }

    @Test
    void oneWrongCitationExitsOneAndNamesNfr3() {
        try (RunFixture fixture = new RunFixture()) {
            fixture.service.modes.put("E04", Mode.WRONG);

            ExitStatus status = fixture.run(fixture.env());

            assertThat(status).isEqualTo(ExitStatus.FAIL);
            assertThat(fixture.output()).contains("verdict: FAIL (NFR3)").contains("WRONG_CITATION");
            assertThat(caseLines(fixture.output()).get(3)).contains("E04").contains("home-energy-guide.pdf p1");
            assertNoSecrets(fixture);
            assertLibraryLeftAsFound(fixture);
        }
    }

    @Test
    void aSlowSetExitsOneAndNamesNfr1() {
        try (RunFixture fixture = new RunFixture()) {
            fixture.service.beforeAnswer = () -> fixture.clock.addAndGet(16_000_000_000L);

            ExitStatus status = fixture.run(fixture.env());

            assertThat(status).isEqualTo(ExitStatus.FAIL);
            assertThat(fixture.output()).contains("verdict: FAIL (NFR1)").contains("p95 16.00 s");
            assertLibraryLeftAsFound(fixture);
        }
    }

    @Test
    void aDeclinedSetBelowEighteenExitsOneAndNamesNfr4() {
        try (RunFixture fixture = new RunFixture()) {
            fixture.service.modes.put("E01", Mode.DECLINE);
            fixture.service.modes.put("E02", Mode.DECLINE);
            fixture.service.modes.put("E03", Mode.DECLINE);

            ExitStatus status = fixture.run(fixture.env());

            assertThat(status).isEqualTo(ExitStatus.FAIL);
            assertThat(fixture.output()).contains("verdict: FAIL (NFR4)").contains("17 of 20");
        }
    }

    @Test
    void twoDeclinedStillPassAndAnAnsweredUnanswerableCaseFailsNfr3() {
        try (RunFixture fixture = new RunFixture()) {
            fixture.service.modes.put("E01", Mode.DECLINE);
            fixture.service.modes.put("E02", Mode.DECLINE);
            fixture.service.modes.put("U03", Mode.WRONG);

            ExitStatus status = fixture.run(fixture.env());

            assertThat(status).isEqualTo(ExitStatus.FAIL);
            assertThat(fixture.output()).contains("verdict: FAIL (NFR3)").contains("ANSWERED_UNANSWERABLE");
        }
    }

    @Test
    void anErrorOnOneCaseIsReportedWithItsCodeAndRequestIdAndNothingElse() {
        try (RunFixture fixture = new RunFixture()) {
            fixture.service.modes.put("E05", Mode.ERROR);

            ExitStatus status = fixture.run(fixture.env());

            assertThat(status).isEqualTo(ExitStatus.PASS);
            assertThat(caseLines(fixture.output()).get(4))
                    .contains("E05")
                    .contains("ERROR")
                    .contains("LLM_UNAVAILABLE")
                    .contains("request-id fake-");
            assertNoSecrets(fixture);
        }
    }

    @Test
    void aFailedDeleteIsListedAndTheVerdictIsUnchanged() {
        try (RunFixture fixture = new RunFixture()) {
            fixture.service.beforeAnswer = () -> {
                fixture.clock.addAndGet(2_000_000_000L);
                FakeLibraryService.Doc doc = fixture.fake.byName("home-energy-guide.pdf");
                fixture.fake.failDeleteOf = doc.id;
            };

            ExitStatus status = fixture.run(fixture.env());

            assertThat(status).isEqualTo(ExitStatus.PASS);
            assertThat(fixture.output())
                    .contains("verdict: PASS")
                    .contains("deleted 3 uploaded sample(s)")
                    .contains("could not delete " + fixture.fake.byName("home-energy-guide.pdf").id)
                    .contains("(delete by hand)");
        }
    }

    @Test
    void aSampleTheLibraryAlreadyHeldIsReusedAndLeft() {
        try (RunFixture fixture = new RunFixture()) {
            fixture.fake.preload("library-visitor-guide.pdf", "ready");

            ExitStatus status = fixture.run(fixture.env());

            assertThat(status).isEqualTo(ExitStatus.PASS);
            assertThat(fixture.output()).contains("library: deleted 3 uploaded sample(s); left 1 reused");
            assertLibraryLeftAsFound(fixture, "library-visitor-guide.pdf");
        }
    }

    @Test
    void aSecondRunAfterACompletedRunFindsTheLibraryAsItWasAndPassesAgain() {
        try (RunFixture fixture = new RunFixture()) {
            assertThat(fixture.run(fixture.env())).isEqualTo(ExitStatus.PASS);
            assertThat(fixture.run(fixture.env())).isEqualTo(ExitStatus.PASS);
            assertLibraryLeftAsFound(fixture);
        }
    }

    // ---- Every could-not-run cause exits 2 and prints no verdict --------------------------------------------------

    private static void assertCouldNotRun(RunFixture fixture, ExitStatus status, String cause) {
        assertThat(status).isEqualTo(ExitStatus.COULD_NOT_RUN);
        assertThat(fixture.output())
                .contains("evaluation: could not run - ")
                .contains(cause)
                .doesNotContain("verdict:")
                .doesNotContain("NFR1");
        assertThat(caseLines(fixture.output())).isEmpty();
        assertNoSecrets(fixture);
    }

    @Test
    void aMissingKeyCouldNotRun() {
        try (RunFixture fixture = new RunFixture()) {
            Map<String, String> env = fixture.env();
            env.remove("API_KEY");

            assertCouldNotRun(fixture, fixture.run(env), "API_KEY is not set");
            assertThat(fixture.fake.server().requests()).isEmpty();
        }
    }

    @Test
    void aMalformedAddressCouldNotRunAndNothingIsCalled() {
        try (RunFixture fixture = new RunFixture()) {
            Map<String, String> env = fixture.env();
            env.put("BASE_URL", "not-an-address");

            assertCouldNotRun(fixture, fixture.run(env), "BASE_URL is not a valid http or https address");
            assertThat(fixture.fake.server().requests()).isEmpty();
        }
    }

    @Test
    void aBrokenDataSetCouldNotRunBeforeAnyCallToTheService() {
        try (RunFixture fixture = new RunFixture()) {
            List<EvaluationCase> cases = new ArrayList<>(fixture.data.caseFile().cases());
            cases.remove(cases.size() - 1);
            DataSet broken = new DataSet(new CaseFile(fixture.data.caseFile().warmUp(), cases), fixture.data.samples());

            ExitStatus status = fixture.run(fixture.env(), broken, step -> {});

            assertCouldNotRun(fixture, status, "exactly 20 answerable and 5 unanswerable");
            assertThat(fixture.fake.server().requests()).isEmpty();
        }
    }

    @Test
    void aPhraseOnTheWrongPageCouldNotRunNamingTheCaseButNotTheText() {
        try (RunFixture fixture = new RunFixture()) {
            List<EvaluationCase> cases = new ArrayList<>(fixture.data.caseFile().cases());
            EvaluationCase first = cases.get(0);
            cases.set(
                    0,
                    new EvaluationCase(
                            first.id(), first.question(), true, first.expectedFileName(), 3, first.factPhrase()));
            DataSet broken = new DataSet(new CaseFile(fixture.data.caseFile().warmUp(), cases), fixture.data.samples());

            ExitStatus status = fixture.run(fixture.env(), broken, step -> {});

            assertCouldNotRun(fixture, status, "case E01");
            assertThat(fixture.output()).doesNotContain(first.factPhrase()).doesNotContain(first.question());
            assertThat(fixture.fake.server().requests()).isEmpty();
        }
    }

    @Test
    void aServiceThatIsNotRunningCouldNotRun() {
        try (RunFixture fixture = new RunFixture()) {
            Map<String, String> env = fixture.env();
            FakeServer gone = FakeServer.start(exchange -> exchange.json(200, "[]"));
            env.put("BASE_URL", gone.baseUrl());
            gone.close();

            assertCouldNotRun(fixture, fixture.run(env), "UNREACHABLE");
        }
    }

    @Test
    void aWrongKeyCouldNotRunAndNothingIsUploaded() {
        try (RunFixture fixture = new RunFixture()) {
            fixture.fake.rejectKey = true;

            assertCouldNotRun(fixture, fixture.run(fixture.env()), "rejected the API key (UNAUTHORIZED)");
            assertThat(fixture.fake.server().requests()).hasSize(1);
        }
    }

    @Test
    void aSampleThatFailsToIngestCouldNotRunAndTheUploadsAreCleanedUp() {
        try (RunFixture fixture = new RunFixture()) {
            fixture.fake.failIngestionOf = "trail-safety-notes.pdf";
            fixture.fake.preload("owner-notes.pdf", "ready");

            ExitStatus status = fixture.run(fixture.env());

            assertCouldNotRun(fixture, status, "trail-safety-notes.pdf could not be processed (UNREADABLE_PDF)");
            assertThat(fixture.output()).contains("library: deleted 4 uploaded sample(s); left 0 reused");
            assertLibraryLeftAsFound(fixture, "owner-notes.pdf");
        }
    }

    @Test
    void samplesThatAreNeverReadyCouldNotRunAfterTheReadyTimeout() {
        try (RunFixture fixture = new RunFixture()) {
            fixture.fake.neverReady = true;

            ExitStatus status = fixture.run(fixture.env());

            assertCouldNotRun(fixture, status, "not ready within 30 s");
            assertLibraryLeftAsFound(fixture);
        }
    }

    @Test
    void aFailedWarmUpCouldNotRunAndNothingIsScored() {
        try (RunFixture fixture = new RunFixture()) {
            fixture.service.failWarmUp = true;

            ExitStatus status = fixture.run(fixture.env());

            assertCouldNotRun(fixture, status, "the warm-up question failed (LLM_UNAVAILABLE)");
            assertThat(fixture.output()).contains("request-id fake-");
            assertLibraryLeftAsFound(fixture);
        }
    }
}
