package dev.docassistant.evaluation.report;

import static org.assertj.core.api.Assertions.assertThat;

import dev.docassistant.evaluation.library.CleanupSummary;
import dev.docassistant.evaluation.scoring.CaseResult;
import dev.docassistant.evaluation.scoring.CheckResult;
import dev.docassistant.evaluation.scoring.Citation;
import dev.docassistant.evaluation.scoring.LatencySummary;
import dev.docassistant.evaluation.scoring.Outcome;
import dev.docassistant.evaluation.scoring.Verdict;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ReportPrinterTest {

    private static final Map<String, String> NAMES = Map.of("id-garden", "garden.pdf", "id-trail", "trail.pdf");
    private final ReportPrinter printer = new ReportPrinter();
    private final ByteArrayOutputStream captured = new ByteArrayOutputStream();
    private final PrintStream out = new PrintStream(captured, true, StandardCharsets.UTF_8);

    private String printed() {
        out.flush();
        return captured.toString(StandardCharsets.UTF_8);
    }

    private static Verdict verdict(boolean nfr1, boolean nfr3, boolean nfr4) {
        return new Verdict(
                List.of(
                        new CheckResult("NFR1", nfr1, "11.84 s", "p95 <= 15 s"),
                        new CheckResult("NFR3", nfr3, "0 wrong, 5/5 declined", "0 wrong, 5/5 declined"),
                        new CheckResult("NFR4", nfr4, "19 of 20", ">= 18 answered of 20")),
                nfr1 && nfr3 && nfr4);
    }

    private static Report report(Verdict verdict, CleanupSummary cleanup) {
        List<CaseResult> results = List.of(
                new CaseResult(
                        "E01",
                        true,
                        "garden.pdf",
                        3,
                        Outcome.MATCHED,
                        8.42,
                        List.of(new Citation("id-garden", 3)),
                        null,
                        null),
                new CaseResult("E02", true, "garden.pdf", 5, Outcome.DECLINED, 2.1, List.of(), null, null),
                new CaseResult(
                        "E03",
                        true,
                        "trail.pdf",
                        2,
                        Outcome.WRONG_CITATION,
                        5.0,
                        List.of(new Citation("id-trail", 2), new Citation("id-unknown", 7)),
                        null,
                        null),
                new CaseResult("U01", false, null, 0, Outcome.DECLINED, 1.95, List.of(), null, null),
                new CaseResult(
                        "E07", true, "garden.pdf", 2, Outcome.ERROR, 90.0, List.of(), "CLIENT_TIMEOUT", "8f3a-1"));
        return new Report(results, NAMES, new LatencySummary(25, 11.84, 7.9, 14.2, 31.2), verdict, cleanup);
    }

    @Test
    void printsTheReportInTheDocumentedLayout() {
        printer.print(out, report(verdict(true, true, true), new CleanupSummary(4, 0, List.of())));

        String text = printed();
        List<String> lines = text.lines().toList();
        assertThat(lines.get(0))
                .startsWith("case ")
                .contains("kind")
                .contains("outcome")
                .contains("expected")
                .contains("seconds");
        assertThat(lines.get(1))
                .startsWith("E01 ")
                .contains("answerable")
                .contains("MATCHED")
                .contains("garden.pdf p3");
        assertThat(lines.get(1)).endsWith("8.42");
        assertThat(lines.get(2)).contains("DECLINED").contains("garden.pdf p5").contains(" - ");
        assertThat(lines.get(4)).contains("unanswerable").contains("DECLINED");
        assertThat(lines.get(5))
                .contains("ERROR")
                .contains("90.00")
                .contains("CLIENT_TIMEOUT")
                .endsWith("request-id 8f3a-1");
        assertThat(text)
                .contains("warm-up (excluded): 31.20 s")
                .contains("latency  p95 11.84 s   median 7.90 s   max 14.20 s   (25 timed)")
                .contains("verdict: PASS")
                .contains("library: deleted 4 uploaded sample(s); left 0 reused");
        assertThat(lines.stream().filter(l -> l.matches("^NFR\\d .*")))
                .hasSize(3)
                .allMatch(l -> l.endsWith("PASS"));
    }

    @Test
    void aCitedDocumentOutsideTheRunPrintsAsOtherDocument() {
        printer.print(out, report(verdict(true, false, true), new CleanupSummary(4, 0, List.of())));

        assertThat(printed()).contains("trail.pdf p2, other-document p7");
    }

    @Test
    void aFailedVerdictNamesEveryFailingCheck() {
        printer.print(out, report(verdict(false, false, true), new CleanupSummary(4, 0, List.of())));

        String text = printed();
        assertThat(text).contains("verdict: FAIL (NFR1, NFR3)");
        assertThat(text.lines().filter(l -> l.matches("^NFR\\d .*") && l.endsWith("FAIL")))
                .hasSize(2);
    }

    @Test
    void theCleanupLineListsReusedAndUndeletedDocuments() {
        assertThat(printer.cleanupLine(new CleanupSummary(2, 1, List.of("id-a", "id-b"))))
                .isEqualTo(
                        "library: deleted 2 uploaded sample(s); left 1 reused; could not delete id-a, id-b (delete by hand)");
        assertThat(printer.cleanupLine(new CleanupSummary(4, 0, List.of())))
                .isEqualTo("library: deleted 4 uploaded sample(s); left 0 reused");
    }

    @Test
    void aStopPrintsOneLineWithTheCauseAndNoVerdict() {
        printer.printCouldNotRun(out, "API_KEY is not set", null);
        printer.printCouldNotRun(out, "the warm-up question failed (LLM_UNAVAILABLE)", "req-9");

        assertThat(printed().lines().toList())
                .containsExactly(
                        "evaluation: could not run - API_KEY is not set",
                        "evaluation: could not run - the warm-up question failed (LLM_UNAVAILABLE) (request-id req-9)");
    }

    @Test
    void aCrashPrintsTheClassAndTheStepOnly() {
        printer.printCrash(out, "IllegalStateException", "questions");

        assertThat(printed().strip())
                .isEqualTo("evaluation: unexpected IllegalStateException during step 'questions'; the run was stopped");
    }

    @Test
    void theLibraryLineOfAStoppedRunIsPrintedOnlyWhenTheLibraryWasTouched() {
        printer.printCleanupIfAny(out, null);
        printer.printCleanupIfAny(out, new CleanupSummary(0, 0, List.of()));
        assertThat(printed()).isEmpty();

        printer.printCleanupIfAny(out, new CleanupSummary(1, 0, List.of()));
        assertThat(printed()).contains("library: deleted 1 uploaded sample(s)");
    }
}
