package dev.docassistant.evaluation.run;

import dev.docassistant.evaluation.cases.CaseFile;
import dev.docassistant.evaluation.testing.FakeLibraryService;
import dev.docassistant.evaluation.testing.ScriptedService;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** A fake service, a fake clock and a way to run the whole program against them and capture what it prints. */
final class RunFixture implements AutoCloseable {

    static final String KEY = "sentinel-key-77c1e9";

    final FakeLibraryService fake = new FakeLibraryService();
    final ScriptedService service;
    final AtomicLong clock = new AtomicLong();
    final DataSet data = DataSet.committed();
    private final ByteArrayOutputStream captured = new ByteArrayOutputStream();

    RunFixture() {
        CaseFile cases = data.caseFile();
        service = new ScriptedService(cases, fake);
        fake.questions = service;
        // Every answer takes two (fake) seconds unless a test says otherwise.
        service.beforeAnswer = () -> clock.addAndGet(2_000_000_000L);
    }

    Map<String, String> env() {
        Map<String, String> env = new HashMap<>();
        env.put("BASE_URL", fake.baseUrl());
        env.put("API_KEY", KEY);
        env.put("READY_TIMEOUT", "30");
        env.put("QUESTION_TIMEOUT", "20");
        return env;
    }

    TopLevelGuard guard(Map<String, String> env, DataSet dataSet, TopLevelGuard.StepProbe probe) {
        return new TopLevelGuard(
                env, dataSet, probe, clock::get, Duration.ofSeconds(5), d -> clock.addAndGet(d.toNanos()));
    }

    /** Runs the program and returns its status; what it printed is in {@link #output()}. */
    ExitStatus run(Map<String, String> env) {
        return run(env, data, step -> {});
    }

    ExitStatus run(Map<String, String> env, DataSet dataSet, TopLevelGuard.StepProbe probe) {
        captured.reset();
        PrintStream out = new PrintStream(captured, true, StandardCharsets.UTF_8);
        ExitStatus status = guard(env, dataSet, probe).run(out);
        out.flush();
        return status;
    }

    String output() {
        return captured.toString(StandardCharsets.UTF_8);
    }

    @Override
    public void close() {
        fake.close();
    }
}
