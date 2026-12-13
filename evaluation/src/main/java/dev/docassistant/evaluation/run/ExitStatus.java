package dev.docassistant.evaluation.run;

/** How a run ends: 0 pass, 1 fail, 2 could not run or crashed (BR24.6, NFR12.22). */
public enum ExitStatus {
    PASS(0),
    FAIL(1),
    COULD_NOT_RUN(2);

    private final int code;

    ExitStatus(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }
}
