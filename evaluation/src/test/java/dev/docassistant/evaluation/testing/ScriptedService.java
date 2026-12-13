package dev.docassistant.evaluation.testing;

import dev.docassistant.evaluation.cases.CaseFile;
import dev.docassistant.evaluation.cases.EvaluationCase;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Answers the questions of the committed case file the way a service would, with a mode per case, for the end-to-end
 * tests. Free-text fields (answer, excerpt, problem title and detail) carry {@link #marker} so tests can prove the
 * report never prints them.
 */
public final class ScriptedService implements FakeLibraryService.QuestionHandler {

    /** What the fake does with one case. */
    public enum Mode {
        CORRECT,
        WRONG,
        DECLINE,
        ERROR
    }

    private final Map<String, EvaluationCase> byQuestion;
    private final FakeLibraryService fake;

    /** Modes by case id; a case without an entry is answered correctly. */
    public final Map<String, Mode> modes = new ConcurrentHashMap<>();

    public volatile Runnable beforeAnswer = () -> {};
    public volatile String marker = "FREE-TEXT-MARKER";
    public volatile boolean failWarmUp;

    public ScriptedService(CaseFile cases, FakeLibraryService fake) {
        this.byQuestion = cases.cases().stream().collect(Collectors.toMap(EvaluationCase::question, c -> c));
        this.fake = fake;
    }

    @Override
    public void answer(FakeServer.Exchange exchange, Set<String> scope, String question) throws Exception {
        beforeAnswer.run();
        EvaluationCase c = byQuestion.get(question);
        if (c == null) {
            if (failWarmUp) {
                problem(exchange);
            } else {
                exchange.json(200, "{\"answered\":false,\"answer\":\"" + marker + "\",\"citations\":[]}");
            }
            return;
        }
        Mode mode = modes.getOrDefault(c.id(), Mode.CORRECT);
        switch (mode) {
            case ERROR -> problem(exchange);
            case DECLINE -> exchange.json(200, "{\"answered\":false,\"answer\":\"" + marker + "\",\"citations\":[]}");
            case WRONG -> exchange.json(200, answered(otherDocument(c), 1));
            case CORRECT -> {
                if (c.answerable()) {
                    exchange.json(200, answered(fake.byName(c.expectedFileName()).id, c.expectedPage()));
                } else {
                    exchange.json(200, "{\"answered\":false,\"answer\":\"" + marker + "\",\"citations\":[]}");
                }
            }
        }
    }

    private String otherDocument(EvaluationCase c) {
        return fake.documents().stream()
                .filter(d -> !d.name.equals(c.expectedFileName()) && d.name.endsWith(".pdf"))
                .filter(d -> !d.name.equals("owner-notes.pdf"))
                .findFirst()
                .orElseThrow()
                .id;
    }

    private String answered(String documentId, int page) {
        return "{\"answered\":true,\"answer\":\"" + marker + "\",\"extra\":true,\"citations\":[{\"documentId\":\""
                + documentId + "\",\"fileName\":\"" + marker + ".pdf\",\"page\":" + page + ",\"excerpt\":\"" + marker
                + "\"}]}";
    }

    private void problem(FakeServer.Exchange exchange) throws Exception {
        exchange.respond(
                503,
                "application/problem+json",
                "{\"code\":\"LLM_UNAVAILABLE\",\"title\":\"" + marker + "\",\"detail\":\"" + marker + "\"}");
    }
}
