package dev.docassistant.evaluation.scoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The three checks and the overall verdict (BR24.1 to BR24.4, NFR4.1). Written before the code (NFR9.3). */
class VerdictCalculatorTest {

    private final VerdictCalculator calculator = new VerdictCalculator();

    private static CaseResult answerable(int n, Outcome outcome) {
        return new CaseResult(String.format("E%02d", n), true, "a.pdf", 1, outcome, 1.0, List.of(), null, null);
    }

    private static CaseResult unanswerable(int n, Outcome outcome) {
        return new CaseResult(String.format("U%02d", n), false, null, 0, outcome, 1.0, List.of(), null, null);
    }

    /** 20 answerable cases: the first {@code matched} MATCHED, then {@code wrong} WRONG_CITATION, then the rest. */
    private static List<CaseResult> results(
            int matched, int wrong, Outcome restOfAnswerable, Outcome unanswerableOutcome) {
        List<CaseResult> list = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            Outcome outcome;
            if (i <= matched) {
                outcome = Outcome.MATCHED;
            } else if (i <= matched + wrong) {
                outcome = Outcome.WRONG_CITATION;
            } else {
                outcome = restOfAnswerable;
            }
            list.add(answerable(i, outcome));
        }
        for (int i = 1; i <= 5; i++) {
            list.add(unanswerable(i, unanswerableOutcome));
        }
        return list;
    }

    private static CheckResult check(Verdict verdict, String id) {
        return verdict.checks().stream()
                .filter(c -> c.id().equals(id))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void aCleanRunPassesAllThreeChecks() {
        Verdict verdict = calculator.calculate(results(20, 0, Outcome.DECLINED, Outcome.DECLINED), 11.84);

        assertThat(verdict.pass()).isTrue();
        assertThat(verdict.checks()).extracting(CheckResult::id).containsExactly("NFR1", "NFR3", "NFR4");
        assertThat(verdict.failedChecks()).isEmpty();
        assertThat(check(verdict, "NFR1").measured()).isEqualTo("11.84 s");
    }

    @Test
    void nfr4FailsAt17PassesAt18AndAt19() {
        assertThat(check(calculator.calculate(results(17, 0, Outcome.DECLINED, Outcome.DECLINED), 5), "NFR4")
                        .passed())
                .isFalse();
        assertThat(check(calculator.calculate(results(18, 0, Outcome.DECLINED, Outcome.DECLINED), 5), "NFR4")
                        .passed())
                .isTrue();
        assertThat(check(calculator.calculate(results(19, 0, Outcome.DECLINED, Outcome.DECLINED), 5), "NFR4")
                        .passed())
                .isTrue();
    }

    @Test
    void wrongCitationsCountAsAnsweredForNfr4ButFailNfr3() {
        Verdict verdict = calculator.calculate(results(17, 1, Outcome.DECLINED, Outcome.DECLINED), 5);

        assertThat(check(verdict, "NFR4").passed()).isTrue();
        assertThat(check(verdict, "NFR3").passed()).isFalse();
        assertThat(verdict.pass()).isFalse();
        assertThat(verdict.failedChecks()).containsExactly("NFR3");
    }

    @Test
    void anAnswerableDeclineOrErrorDoesNotBreachNfr3() {
        List<CaseResult> list = results(18, 0, Outcome.DECLINED, Outcome.DECLINED);
        list.set(19, answerable(20, Outcome.ERROR));

        Verdict verdict = calculator.calculate(list, 5);

        assertThat(check(verdict, "NFR3").passed()).isTrue();
        assertThat(check(verdict, "NFR4").passed()).isTrue();
        assertThat(verdict.pass()).isTrue();
    }

    @Test
    void anUnanswerableErrorIsNotADecline() {
        List<CaseResult> list = results(20, 0, Outcome.DECLINED, Outcome.DECLINED);
        list.set(24, unanswerable(5, Outcome.ERROR));

        Verdict verdict = calculator.calculate(list, 5);

        assertThat(check(verdict, "NFR3").passed()).isFalse();
        assertThat(check(verdict, "NFR3").measured()).isEqualTo("0 wrong, 4/5 declined");
    }

    @Test
    void anAnsweredUnanswerableCaseFailsNfr3() {
        Verdict verdict = calculator.calculate(results(20, 0, Outcome.DECLINED, Outcome.ANSWERED_UNANSWERABLE), 5);

        assertThat(check(verdict, "NFR3").passed()).isFalse();
        assertThat(check(verdict, "NFR3").measured()).isEqualTo("0 wrong, 0/5 declined");
    }

    @Test
    void p95IsComparedUnroundedAgainst15Seconds() {
        List<CaseResult> list = results(20, 0, Outcome.DECLINED, Outcome.DECLINED);

        assertThat(check(calculator.calculate(list, 15.0), "NFR1").passed()).isTrue();
        Verdict slightlyOver = calculator.calculate(list, 15.004);
        assertThat(check(slightlyOver, "NFR1").passed()).isFalse();
        assertThat(check(slightlyOver, "NFR1").measured()).isEqualTo("15.00 s");
    }

    @Test
    void theOverallVerdictNeedsAllThreeAndNamesEveryFailingCheck() {
        Verdict verdict = calculator.calculate(results(10, 1, Outcome.DECLINED, Outcome.ANSWERED_UNANSWERABLE), 30);

        assertThat(verdict.pass()).isFalse();
        assertThat(verdict.failedChecks()).containsExactly("NFR1", "NFR3", "NFR4");
    }

    @Test
    void aSlowRunAloneFailsOnlyNfr1() {
        Verdict verdict = calculator.calculate(results(20, 0, Outcome.DECLINED, Outcome.DECLINED), 16.5);

        assertThat(verdict.pass()).isFalse();
        assertThat(verdict.failedChecks()).containsExactly("NFR1");
    }
}
