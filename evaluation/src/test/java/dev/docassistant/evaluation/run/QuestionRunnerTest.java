package dev.docassistant.evaluation.run;

import static dev.docassistant.evaluation.testing.FakeServer.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.docassistant.evaluation.CouldNotRunException;
import dev.docassistant.evaluation.cases.CaseFile;
import dev.docassistant.evaluation.cases.EvaluationCase;
import dev.docassistant.evaluation.cases.WarmUpQuestion;
import dev.docassistant.evaluation.client.ApiKey;
import dev.docassistant.evaluation.client.QuestionScope;
import dev.docassistant.evaluation.client.ServiceClient;
import dev.docassistant.evaluation.scoring.CaseResult;
import dev.docassistant.evaluation.scoring.Citation;
import dev.docassistant.evaluation.scoring.CitationScorer;
import dev.docassistant.evaluation.scoring.Outcome;
import dev.docassistant.evaluation.testing.FakeServer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class QuestionRunnerTest {

    private static final CaseFile CASES = CaseFile.loadCommitted();
    private static final Map<String, String> IDS = ids();
    private static final QuestionScope SCOPE = new QuestionScope(idSet(IDS));
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final long ONE_AND_A_HALF_SECONDS = 1_500_000_000L;

    private static Map<String, String> ids() {
        Map<String, String> map = new LinkedHashMap<>();
        int n = 10;
        for (String name : List.of(
                "community-garden-handbook.pdf",
                "home-energy-guide.pdf",
                "library-visitor-guide.pdf",
                "trail-safety-notes.pdf")) {
            map.put(name, id(++n));
        }
        return map;
    }

    private static java.util.Set<String> idSet(Map<String, String> map) {
        return new java.util.TreeSet<>(map.values());
    }

    private static ServiceClient client(FakeServer server, Duration limit) {
        return new ServiceClient(server.baseUrl(), new ApiKey("sentinel-key"), Duration.ofSeconds(2), limit, limit);
    }

    private static String questionOf(FakeServer.Seen seen) {
        return JSON.readTree(seen.body()).path("question").stringValue();
    }

    private static EvaluationCase caseOf(String question) {
        return CASES.cases().stream()
                .filter(c -> c.question().equals(question))
                .findFirst()
                .orElse(null);
    }

    /** The answer a correct service gives: the expected citation, or a decline for an unanswerable case. */
    private static void correctAnswer(FakeServer.Exchange exchange, String question) throws Exception {
        EvaluationCase c = caseOf(question);
        if (c == null || !c.answerable()) {
            exchange.json(200, "{\"answered\":false,\"answer\":\"x\",\"citations\":[]}");
        } else {
            exchange.json(
                    200,
                    "{\"answered\":true,\"answer\":\"x\",\"citations\":[{\"documentId\":\""
                            + IDS.get(c.expectedFileName()) + "\",\"fileName\":\"f\",\"page\":" + c.expectedPage()
                            + ",\"excerpt\":\"e\"}]}");
        }
    }

    private static QuestionRunner runner(ServiceClient client, AtomicLong clock) {
        return new QuestionRunner(client, new CitationScorer(), clock::get, SCOPE, IDS, "ab12cd34");
    }

    @Test
    void asksTheWarmUpThenTheCasesInOrderOneAtATimeScopedToTheSamples() throws Exception {
        List<String> questions = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maxInFlight = new AtomicInteger();
        AtomicLong clock = new AtomicLong();
        try (FakeServer server = FakeServer.start(exchange -> {
                    maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
                    String question = questionOf(exchange.request());
                    questions.add(question);
                    Thread.sleep(2);
                    inFlight.decrementAndGet();
                    clock.addAndGet(ONE_AND_A_HALF_SECONDS);
                    correctAnswer(exchange, question);
                });
                ServiceClient client = client(server, Duration.ofSeconds(5))) {

            QuestionRunner.Result result = runner(client, clock).run(CASES);

            List<String> expected = new ArrayList<>();
            expected.add(CASES.warmUp().question());
            CASES.cases().forEach(c -> expected.add(c.question()));
            assertThat(questions).containsExactlyElementsOf(expected);
            assertThat(maxInFlight.get()).isEqualTo(1);
            assertThat(result.results())
                    .extracting(CaseResult::caseId)
                    .startsWith("E01", "E02")
                    .endsWith("U05");
            assertThat(result.results()).hasSize(25);
            assertThat(result.results().stream().filter(r -> r.answerable()))
                    .allMatch(r -> r.outcome() == Outcome.MATCHED);
            assertThat(result.results().stream().filter(r -> !r.answerable()))
                    .allMatch(r -> r.outcome() == Outcome.DECLINED);

            // Every question carries exactly the sample ids, and the documented request id forms.
            for (FakeServer.Seen seen : server.requests()) {
                List<String> scope = new ArrayList<>();
                JSON.readTree(seen.body()).path("documentIds").forEach(n -> scope.add(n.stringValue()));
                assertThat(scope).containsExactlyInAnyOrderElementsOf(IDS.values());
            }
            assertThat(server.requests().get(0).header("X-Request-Id")).isEqualTo("eval-ab12cd34-warmup");
            assertThat(server.requests().get(1).header("X-Request-Id")).isEqualTo("eval-ab12cd34-E01");
            assertThat(server.requests().get(25).header("X-Request-Id")).isEqualTo("eval-ab12cd34-U05");
        }
    }

    @Test
    void theWarmUpIsLeftOutOfTheTimings() throws Exception {
        AtomicLong clock = new AtomicLong();
        try (FakeServer server = FakeServer.start(exchange -> {
                    String question = questionOf(exchange.request());
                    clock.addAndGet(
                            question.equals(CASES.warmUp().question()) ? 31_000_000_000L : ONE_AND_A_HALF_SECONDS);
                    correctAnswer(exchange, question);
                });
                ServiceClient client = client(server, Duration.ofSeconds(5))) {

            QuestionRunner.Result result = runner(client, clock).run(CASES);

            assertThat(result.warmUpSeconds()).isEqualTo(31.0);
            assertThat(result.results()).hasSize(25).allMatch(r -> r.seconds() == 1.5);
        }
    }

    @Test
    void anErrorOnOneCaseIsRecordedAtItsElapsedTimeAndTheRunGoesOn() throws Exception {
        AtomicLong clock = new AtomicLong();
        String failing = CASES.cases().get(6).question(); // E07
        try (FakeServer server = FakeServer.start(exchange -> {
                    String question = questionOf(exchange.request());
                    if (question.equals(failing)) {
                        clock.addAndGet(2_000_000_000L);
                        exchange.header("X-Request-Id", "srv-503");
                        exchange.respond(
                                503,
                                "application/problem+json",
                                "{\"code\":\"LLM_UNAVAILABLE\",\"detail\":\"SECRET\"}");
                    } else {
                        clock.addAndGet(ONE_AND_A_HALF_SECONDS);
                        correctAnswer(exchange, question);
                    }
                });
                ServiceClient client = client(server, Duration.ofSeconds(5))) {

            QuestionRunner.Result result = runner(client, clock).run(CASES);

            CaseResult e07 = result.results().get(6);
            assertThat(e07.caseId()).isEqualTo("E07");
            assertThat(e07.outcome()).isEqualTo(Outcome.ERROR);
            assertThat(e07.errorCode()).isEqualTo("LLM_UNAVAILABLE");
            assertThat(e07.requestId()).isEqualTo("srv-503");
            assertThat(e07.seconds()).isEqualTo(2.0);
            assertThat(e07.cited()).isEmpty();
            assertThat(result.results()).hasSize(25);
            assertThat(result.results().stream().filter(r -> r.outcome() == Outcome.ERROR))
                    .hasSize(1);
            assertThat(result.results().get(24).caseId()).isEqualTo("U05");
        }
    }

    @Test
    void aScorerMadeSlowDoesNotChangeAMeasuredTime() throws Exception {
        AtomicLong clock = new AtomicLong();
        CitationScorer slowScorer = new CitationScorer() {
            @Override
            public Outcome score(
                    boolean answerable,
                    String expectedDocumentId,
                    int expectedPage,
                    Optional<dev.docassistant.evaluation.scoring.AnswerView> answer) {
                clock.addAndGet(1_000_000_000L); // one second of "scoring work"
                return super.score(answerable, expectedDocumentId, expectedPage, answer);
            }
        };
        try (FakeServer server = FakeServer.start(exchange -> {
                    clock.addAndGet(ONE_AND_A_HALF_SECONDS);
                    correctAnswer(exchange, questionOf(exchange.request()));
                });
                ServiceClient client = client(server, Duration.ofSeconds(5))) {

            QuestionRunner runner = new QuestionRunner(client, slowScorer, clock::get, SCOPE, IDS, "ab12cd34");
            QuestionRunner.Result result = runner.run(CASES);

            assertThat(result.results()).allMatch(r -> r.seconds() == 1.5);
        }
    }

    @Test
    void aTimedOutCaseKeepsItsElapsedTimeAndTheRunGoesOn() throws Exception {
        CaseFile tiny = new CaseFile(
                new WarmUpQuestion("warm"),
                List.of(
                        new EvaluationCase(
                                "E01",
                                "stall please",
                                true,
                                IDS.keySet().iterator().next(),
                                2,
                                "p"),
                        new EvaluationCase("U01", "plain one", false, null, null, "q")));
        try (FakeServer server = FakeServer.start(exchange -> {
                    String question = questionOf(exchange.request());
                    if (question.equals("stall please")) {
                        exchange.stallBeforeHeaders();
                    } else {
                        exchange.json(200, "{\"answered\":false,\"citations\":[]}");
                    }
                });
                ServiceClient client = client(server, Duration.ofMillis(400))) {

            QuestionRunner runner =
                    new QuestionRunner(client, new CitationScorer(), System::nanoTime, SCOPE, IDS, "ab12cd34");
            QuestionRunner.Result result = runner.run(tiny);

            CaseResult timedOut = result.results().get(0);
            assertThat(timedOut.outcome()).isEqualTo(Outcome.ERROR);
            assertThat(timedOut.errorCode()).isEqualTo("CLIENT_TIMEOUT");
            assertThat(timedOut.seconds()).isBetween(0.35, 2.5);
            assertThat(result.results().get(1).outcome()).isEqualTo(Outcome.DECLINED);
        }
    }

    @Test
    void aRealDelayIsMeasuredWithinAGenerousTolerance() throws Exception {
        CaseFile tiny = new CaseFile(
                new WarmUpQuestion("warm"), List.of(new EvaluationCase("U01", "slow one", false, null, null, "q")));
        try (FakeServer server = FakeServer.start(exchange -> {
                    if (questionOf(exchange.request()).equals("slow one")) {
                        Thread.sleep(1000);
                    }
                    exchange.json(200, "{\"answered\":false,\"citations\":[]}");
                });
                ServiceClient client = client(server, Duration.ofSeconds(10))) {

            QuestionRunner runner =
                    new QuestionRunner(client, new CitationScorer(), System::nanoTime, SCOPE, IDS, "ab12cd34");
            QuestionRunner.Result result = runner.run(tiny);

            // The delay plus a small overhead: never less than the delay, and well under the loosest bound.
            assertThat(result.results().get(0).seconds()).isBetween(0.95, 3.0);
            assertThat(result.warmUpSeconds()).isLessThan(0.9);
        }
    }

    @Test
    void aFailedWarmUpEndsTheRunBeforeAnyCase() throws Exception {
        AtomicLong clock = new AtomicLong();
        try (FakeServer server = FakeServer.start(exchange -> {
                    exchange.header("X-Request-Id", "srv-warm");
                    exchange.respond(503, "application/problem+json", "{\"code\":\"LLM_UNAVAILABLE\"}");
                });
                ServiceClient client = client(server, Duration.ofSeconds(5))) {

            assertThatThrownBy(() -> runner(client, clock).run(CASES))
                    .isInstanceOf(CouldNotRunException.class)
                    .hasMessageContaining("warm-up")
                    .hasMessageContaining("LLM_UNAVAILABLE")
                    .satisfies(e ->
                            assertThat(((CouldNotRunException) e).requestId()).isEqualTo("srv-warm"));
            assertThat(server.requests()).hasSize(1);
        }
    }

    @Test
    void aWrongCitationAndADeclinedAnswerableCaseAreScoredAsSuch() throws Exception {
        AtomicLong clock = new AtomicLong();
        String wrongQuestion = CASES.cases().get(0).question(); // E01
        String declinedQuestion = CASES.cases().get(1).question(); // E02
        try (FakeServer server = FakeServer.start(exchange -> {
                    String question = questionOf(exchange.request());
                    if (question.equals(wrongQuestion)) {
                        exchange.json(
                                200,
                                "{\"answered\":true,\"citations\":[{\"documentId\":\""
                                        + IDS.get("trail-safety-notes.pdf") + "\",\"page\":1}]}");
                    } else if (question.equals(declinedQuestion)) {
                        exchange.json(200, "{\"answered\":false,\"citations\":[]}");
                    } else {
                        correctAnswer(exchange, question);
                    }
                });
                ServiceClient client = client(server, Duration.ofSeconds(5))) {

            QuestionRunner.Result result = runner(client, clock).run(CASES);

            assertThat(result.results().get(0).outcome()).isEqualTo(Outcome.WRONG_CITATION);
            assertThat(result.results().get(0).cited())
                    .containsExactly(new Citation(IDS.get("trail-safety-notes.pdf"), 1));
            assertThat(result.results().get(1).outcome()).isEqualTo(Outcome.DECLINED);
            assertThat(result.results().stream().map(CaseResult::outcome).collect(Collectors.toSet()))
                    .contains(Outcome.MATCHED);
        }
    }
}
