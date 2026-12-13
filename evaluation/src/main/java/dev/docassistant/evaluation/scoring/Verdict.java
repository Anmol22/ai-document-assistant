package dev.docassistant.evaluation.scoring;

import java.util.List;

/** The three checks and the overall verdict; it passes only when every check passes (BR24.4). */
public record Verdict(List<CheckResult> checks, boolean pass) {

    public Verdict {
        checks = List.copyOf(checks);
    }

    /** The ids of the checks that failed, in check order. */
    public List<String> failedChecks() {
        return checks.stream()
                .filter(check -> !check.passed())
                .map(CheckResult::id)
                .toList();
    }
}
