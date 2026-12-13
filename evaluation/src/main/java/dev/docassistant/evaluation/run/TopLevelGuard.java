package dev.docassistant.evaluation.run;

import dev.docassistant.evaluation.CouldNotRunException;
import dev.docassistant.evaluation.cases.DataSetException;
import dev.docassistant.evaluation.client.ServiceClient;
import dev.docassistant.evaluation.library.CleanupSummary;
import dev.docassistant.evaluation.library.LibrarySession;
import dev.docassistant.evaluation.report.Report;
import dev.docassistant.evaluation.report.ReportPrinter;
import dev.docassistant.evaluation.samples.SampleTextCheck;
import dev.docassistant.evaluation.scoring.CaseResult;
import dev.docassistant.evaluation.scoring.CitationScorer;
import dev.docassistant.evaluation.scoring.LatencySummary;
import dev.docassistant.evaluation.scoring.Percentiles;
import dev.docassistant.evaluation.scoring.Verdict;
import dev.docassistant.evaluation.scoring.VerdictCalculator;
import java.io.PrintStream;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * The order of a run, and the guard around it: the one place that decides the exit status. Whatever happens, the
 * library cleanup is attempted (BR21.6), one safe line is printed for a stop or a crash (BR24.6, NFR12.22), and the
 * exit status is 0 (pass), 1 (fail) or 2 (could not run, or an unexpected failure). It never prints an exception
 * message or stack trace, because those can carry request text.
 */
public final class TopLevelGuard {

    /** Called as each step begins; tests use it to inject a failure at a named step. */
    @FunctionalInterface
    public interface StepProbe {
        void enter(String step);
    }

    /** The steps of a run, in order. */
    public static final List<String> STEPS = List.of(
            "settings", "cases", "samples", "preflight", "library", "questions", "verdict", "cleanup", "report");

    private final Map<String, String> environment;
    private final DataSet data;
    private final StepProbe probe;
    private final LongSupplier nanoClock;
    private final Duration pollInterval;
    private final LibrarySession.Sleeper sleeper;
    private final ReportPrinter printer = new ReportPrinter();

    public TopLevelGuard(
            Map<String, String> environment,
            DataSet data,
            StepProbe probe,
            LongSupplier nanoClock,
            Duration pollInterval,
            LibrarySession.Sleeper sleeper) {
        this.environment = environment;
        this.data = data;
        this.probe = probe;
        this.nanoClock = nanoClock;
        this.pollInterval = pollInterval;
        this.sleeper = sleeper;
    }

    /** The real run: the committed data, the real clock, a poll every 2 seconds. */
    public static TopLevelGuard production(Map<String, String> environment) {
        return new TopLevelGuard(
                environment,
                null,
                step -> {},
                System::nanoTime,
                Duration.ofSeconds(2),
                duration -> Thread.sleep(duration));
    }

    public ExitStatus run(PrintStream out) {
        String step = "settings";
        ServiceClient client = null;
        LibrarySession session = null;
        QuestionRunner.Result asked = null;
        CouldNotRunException stop = null;
        Throwable crash = null;
        String crashStep = null;
        try {
            probe.enter(step);
            RunSettings settings = RunSettings.fromEnvironment(environment);

            step = "cases";
            probe.enter(step);
            DataSet dataSet = data != null ? data : DataSet.committed();
            dataSet.caseFile().validate(SampleTextCheck.pageCounts(dataSet.samples()));

            step = "samples";
            probe.enter(step);
            SampleTextCheck.check(dataSet.caseFile(), dataSet.samples());

            step = "preflight";
            probe.enter(step);
            String tag = RunTag.random();
            client = ServiceClient.create(settings.baseUrl(), settings.apiKey(), settings.questionTimeout());
            session = new LibrarySession(client, tag, settings.readyTimeout(), pollInterval, nanoClock, sleeper);
            session.preflight();

            step = "library";
            probe.enter(step);
            session.prepare(dataSet.samples());

            step = "questions";
            probe.enter(step);
            QuestionRunner runner = new QuestionRunner(
                    client, new CitationScorer(), nanoClock, session.scope(), session.idsByFileName(), tag);
            asked = runner.run(dataSet.caseFile());
        } catch (CouldNotRunException e) {
            stop = e;
        } catch (DataSetException e) {
            stop = new CouldNotRunException(e.getMessage());
        } catch (Exception | Error e) {
            crash = e;
            crashStep = step;
        }

        Report report = null;
        if (asked != null && stop == null && crash == null) {
            try {
                step = "verdict";
                probe.enter(step);
                report = buildReport(asked, session);
            } catch (Exception | Error e) {
                crash = e;
                crashStep = step;
            }
        }

        CleanupSummary cleanup = null;
        try {
            probe.enter("cleanup");
        } catch (Exception | Error e) {
            if (crash == null) {
                crash = e;
                crashStep = "cleanup";
            }
        }
        try {
            if (session != null) {
                cleanup = session.cleanup();
            }
        } catch (Exception | Error e) {
            if (crash == null) {
                crash = e;
                crashStep = "cleanup";
            }
        } finally {
            if (client != null) {
                client.close();
            }
        }

        return finish(out, report, cleanup, stop, crash, crashStep);
    }

    private Report buildReport(QuestionRunner.Result asked, LibrarySession session) {
        List<Double> timings = asked.results().stream().map(CaseResult::seconds).toList();
        LatencySummary latency = Percentiles.summarize(timings, asked.warmUpSeconds());
        Verdict verdict = new VerdictCalculator().calculate(asked.results(), latency.p95());
        // The cleanup note is filled in after cleanup; the report is rebuilt then.
        return new Report(asked.results(), session.fileNamesById(), latency, verdict, null);
    }

    private ExitStatus finish(
            PrintStream out,
            Report report,
            CleanupSummary cleanup,
            CouldNotRunException stop,
            Throwable crash,
            String crashStep) {
        try {
            if (crash != null) {
                printer.printCrash(out, crash.getClass().getSimpleName(), crashStep);
                printer.printCleanupIfAny(out, cleanup);
                return ExitStatus.COULD_NOT_RUN;
            }
            if (stop != null) {
                printer.printCouldNotRun(out, stop.getMessage(), stop.requestId());
                printer.printCleanupIfAny(out, cleanup);
                return ExitStatus.COULD_NOT_RUN;
            }
            probe.enter("report");
            printer.print(
                    out,
                    new Report(report.results(), report.fileNamesById(), report.latency(), report.verdict(), cleanup));
            return report.verdict().pass() ? ExitStatus.PASS : ExitStatus.FAIL;
        } catch (Exception | Error e) {
            printer.printCrash(out, e.getClass().getSimpleName(), "report");
            printer.printCleanupIfAny(out, cleanup);
            return ExitStatus.COULD_NOT_RUN;
        }
    }
}
