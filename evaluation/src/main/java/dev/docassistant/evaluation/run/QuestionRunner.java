package dev.docassistant.evaluation.run;

import dev.docassistant.evaluation.CouldNotRunException;
import dev.docassistant.evaluation.cases.CaseFile;
import dev.docassistant.evaluation.cases.EvaluationCase;
import dev.docassistant.evaluation.client.QuestionScope;
import dev.docassistant.evaluation.client.ServiceClient;
import dev.docassistant.evaluation.client.ServiceClient.AskResult;
import dev.docassistant.evaluation.scoring.AnswerView;
import dev.docassistant.evaluation.scoring.CaseResult;
import dev.docassistant.evaluation.scoring.CitationScorer;
import dev.docassistant.evaluation.scoring.Outcome;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * Asks the warm-up question and then the cases, one at a time, in case-file order (BR22.1), and times each call with a
 * monotonic clock from just before it is sent to when its whole response has been read (BR23.1). Parsing and scoring
 * happen after the clock stops (NFR1.16).
 */
public final class QuestionRunner {

    private static final double NANOS_PER_SECOND = 1_000_000_000.0;

    private final ServiceClient client;
    private final CitationScorer scorer;
    private final LongSupplier nanoClock;
    private final QuestionScope scope;
    private final Map<String, String> idsByFileName;
    private final String tag;

    /** The warm-up time, kept for information only, and the 25 case results. */
    public record Result(double warmUpSeconds, List<CaseResult> results) {

        public Result {
            results = List.copyOf(results);
        }
    }

    public QuestionRunner(
            ServiceClient client,
            CitationScorer scorer,
            LongSupplier nanoClock,
            QuestionScope scope,
            Map<String, String> idsByFileName,
            String tag) {
        this.client = client;
        this.scorer = scorer;
        this.nanoClock = nanoClock;
        this.scope = scope;
        this.idsByFileName = idsByFileName;
        this.tag = tag;
    }

    public Result run(CaseFile file) {
        double warmUp = warmUp(file.warmUp().question());
        List<CaseResult> results = new ArrayList<>();
        for (EvaluationCase c : file.cases()) {
            results.add(ask(c));
        }
        return new Result(warmUp, results);
    }

    /** BR20.4: asked once, never scored; a failure ends the run because nothing later would mean anything. */
    private double warmUp(String question) {
        long started = nanoClock.getAsLong();
        AskResult result = client.ask(scope, question, RunTag.requestId(tag, "warmup"));
        double seconds = (nanoClock.getAsLong() - started) / NANOS_PER_SECOND;
        if (!result.info().ok()) {
            throw new CouldNotRunException(
                    "the warm-up question failed (" + result.info().errorCode() + ")",
                    result.info().requestId());
        }
        return seconds;
    }

    private CaseResult ask(EvaluationCase c) {
        long started = nanoClock.getAsLong();
        AskResult result = client.ask(scope, c.question(), RunTag.requestId(tag, c.id()));
        long finished = nanoClock.getAsLong();
        double seconds = (finished - started) / NANOS_PER_SECOND;

        // The clock has stopped: scoring and building the result may take as long as they like.
        String expectedId = c.answerable() ? idsByFileName.get(c.expectedFileName()) : null;
        int expectedPage = c.answerable() ? c.expectedPage() : 0;
        Optional<AnswerView> answer = result.info().ok() ? Optional.of(result.answer()) : Optional.empty();
        Outcome outcome = scorer.score(c.answerable(), expectedId, expectedPage, answer);
        boolean failed = outcome == Outcome.ERROR;
        return new CaseResult(
                c.id(),
                c.answerable(),
                c.expectedFileName(),
                expectedPage,
                outcome,
                seconds,
                answer.map(a -> a.citations()).orElse(List.of()),
                failed ? result.info().errorCode() : null,
                failed ? result.info().requestId() : null);
    }
}
