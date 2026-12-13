package dev.docassistant.evaluation.report;

import dev.docassistant.evaluation.library.CleanupSummary;
import dev.docassistant.evaluation.scoring.CaseResult;
import dev.docassistant.evaluation.scoring.CheckResult;
import dev.docassistant.evaluation.scoring.Citation;
import java.io.PrintStream;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Writes the report to the stream it is given, from enumerations, numbers, case ids, sample file names, request ids and
 * error codes only (BR24.5, NFR8.22). It is one of the two classes that write to the terminal.
 */
public final class ReportPrinter {

    /** What a cited document id prints as when it is not one of the run's samples. */
    public static final String OTHER_DOCUMENT = "other-document";

    public void print(PrintStream out, Report report) {
        out.println(String.format(
                Locale.ROOT,
                "%-5s %-13s %-22s %-36s %-36s %8s",
                "case",
                "kind",
                "outcome",
                "expected",
                "cited",
                "seconds"));
        for (CaseResult result : report.results()) {
            out.println(line(result, report.fileNamesById()));
        }
        out.println();
        out.println(String.format(
                Locale.ROOT, "warm-up (excluded): %.2f s", report.latency().warmUp()));
        out.println(String.format(
                Locale.ROOT,
                "latency  p95 %.2f s   median %.2f s   max %.2f s   (%d timed)",
                report.latency().p95(),
                report.latency().median(),
                report.latency().max(),
                report.latency().count()));
        for (CheckResult check : report.verdict().checks()) {
            out.println(String.format(
                    Locale.ROOT,
                    "%-5s %-24s %-26s %s",
                    check.id(),
                    check.threshold(),
                    check.measured(),
                    check.passed() ? "PASS" : "FAIL"));
        }
        out.println(
                report.verdict().pass()
                        ? "verdict: PASS"
                        : "verdict: FAIL (" + String.join(", ", report.verdict().failedChecks()) + ")");
        out.println(cleanupLine(report.cleanup()));
    }

    private static String line(CaseResult result, Map<String, String> fileNamesById) {
        String expected = result.answerable() ? result.expectedFileName() + " p" + result.expectedPage() : "-";
        String cited = result.cited().isEmpty()
                ? "-"
                : result.cited().stream().map(c -> citedText(c, fileNamesById)).collect(Collectors.joining(", "));
        String base = String.format(
                Locale.ROOT,
                "%-5s %-13s %-22s %-36s %-36s %8.2f",
                result.caseId(),
                result.answerable() ? "answerable" : "unanswerable",
                result.outcome(),
                expected,
                cited,
                result.seconds());
        if (result.errorCode() == null) {
            return base;
        }
        return base + "  " + result.errorCode()
                + (result.requestId() == null ? "" : "  request-id " + result.requestId());
    }

    private static String citedText(Citation citation, Map<String, String> fileNamesById) {
        return fileNamesById.getOrDefault(citation.documentId(), OTHER_DOCUMENT) + " p" + citation.page();
    }

    /** One line about the library: what was deleted, what was left, and anything that could not be deleted. */
    public String cleanupLine(CleanupSummary cleanup) {
        String line = "library: deleted " + cleanup.deleted() + " uploaded sample(s); left " + cleanup.reusedLeft()
                + " reused";
        if (!cleanup.notDeleted().isEmpty()) {
            line += "; could not delete " + String.join(", ", cleanup.notDeleted()) + " (delete by hand)";
        }
        return line;
    }

    /** The one line of a run that could not ask all its questions (BR24.6). It carries no verdict. */
    public void printCouldNotRun(PrintStream out, String cause, String requestId) {
        out.println(
                "evaluation: could not run - " + cause + (requestId == null ? "" : " (request-id " + requestId + ")"));
    }

    /** The one safe line of an unexpected failure: the exception's class name and the step, never its message. */
    public void printCrash(PrintStream out, String exceptionClass, String step) {
        out.println("evaluation: unexpected " + exceptionClass + " during step '" + step + "'; the run was stopped");
    }

    /** The library line of a run that stopped, printed only when the run touched the library. */
    public void printCleanupIfAny(PrintStream out, CleanupSummary cleanup) {
        if (cleanup != null && (cleanup.any())) {
            out.println(cleanupLine(cleanup));
        }
    }
}
