package dev.docassistant.evaluation.scoring;

import java.util.List;
import java.util.Locale;

/** The three checks and the overall verdict (BR24.1 to BR24.4). Pure code, no I/O. */
public final class VerdictCalculator {

    /** NFR1: p95 answer time at most this many seconds. */
    public static final double P95_LIMIT_SECONDS = 15.0;

    /** NFR4: at least this many of the 20 answerable questions are answered. */
    public static final int MIN_ANSWERED = 18;

    /** NFR3: every one of the 5 unanswerable questions is declined. */
    public static final int UNANSWERABLE_CASES = 5;

    public Verdict calculate(List<CaseResult> results, double p95Seconds) {
        int wrong = 0;
        int answered = 0;
        int declinedUnanswerable = 0;
        int answerableTotal = 0;
        for (CaseResult result : results) {
            if (result.outcome() == Outcome.WRONG_CITATION) {
                wrong++;
            }
            if (result.answerable()) {
                answerableTotal++;
                if (result.outcome() == Outcome.MATCHED || result.outcome() == Outcome.WRONG_CITATION) {
                    answered++;
                }
            } else if (result.outcome() == Outcome.DECLINED) {
                declinedUnanswerable++;
            }
        }

        // The limit is compared on the unrounded value; only the shown text is rounded.
        CheckResult nfr1 = new CheckResult(
                "NFR1",
                p95Seconds <= P95_LIMIT_SECONDS,
                String.format(Locale.ROOT, "%.2f s", p95Seconds),
                "p95 <= 15 s");
        CheckResult nfr3 = new CheckResult(
                "NFR3",
                wrong == 0 && declinedUnanswerable == UNANSWERABLE_CASES,
                wrong + " wrong, " + declinedUnanswerable + "/" + UNANSWERABLE_CASES + " declined",
                "0 wrong, 5/5 declined");
        CheckResult nfr4 = new CheckResult(
                "NFR4", answered >= MIN_ANSWERED, answered + " of " + answerableTotal, ">= 18 answered of 20");

        List<CheckResult> checks = List.of(nfr1, nfr3, nfr4);
        boolean pass = checks.stream().allMatch(CheckResult::passed);
        return new Verdict(checks, pass);
    }
}
