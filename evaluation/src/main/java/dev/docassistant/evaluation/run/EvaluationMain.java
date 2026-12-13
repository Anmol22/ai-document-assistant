package dev.docassistant.evaluation.run;

/** Starts one run against the service named by the environment and exits with its status. */
public final class EvaluationMain {

    private EvaluationMain() {}

    public static void main(String[] args) {
        System.exit(TopLevelGuard.production(System.getenv()).run(System.out).code());
    }
}
