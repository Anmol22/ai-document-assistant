package dev.docassistant.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Exercises the real gateway against a JDK HttpServer that speaks the OpenAI-compatible JSON shapes. */
@ExtendWith(OutputCaptureExtension.class)
class ModelGatewayTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private HttpServer server;
    private ExecutorService serverThreads;
    private final ExecutorService callers = Executors.newCachedThreadPool();
    private String baseUrl;
    private final AtomicInteger embeddingRequests = new AtomicInteger();
    private final AtomicInteger chatRequests = new AtomicInteger();
    private final AtomicInteger chatsInFlight = new AtomicInteger();
    private final AtomicInteger maxChatsInFlight = new AtomicInteger();
    private final List<Integer> batchSizes = new CopyOnWriteArrayList<>();
    private final List<String> authorizationHeaders = new CopyOnWriteArrayList<>();
    private final List<JsonNode> chatBodies = new CopyOnWriteArrayList<>();
    private final List<String> chatArrivals = new CopyOnWriteArrayList<>();
    private volatile long chatDelayMs = 0;
    private volatile long embeddingDelayMs = 0;
    private volatile int chatStatus = 200;
    private volatile String chatFinishReason = "stop";
    private volatile String chatRawBody;
    private final AtomicInteger modelsRequests = new AtomicInteger();
    private volatile long modelsDelayMs = 0;
    private volatile int modelsStatus = 200;
    private volatile int redirectStatus = 0;
    private volatile String redirectLocation;
    /** One HTTP status per embedding request, in order; 200 or an empty queue answers normally. */
    private final Queue<Integer> embeddingStatuses = new ConcurrentLinkedQueue<>();

    // --- u3 retry profiles (BR13.6; reliability-design §5) --------------------------------------------------

    @Test
    void ingestionRetriesA503AndSucceedsOnTheSecondCall(CapturedOutput output) {
        embeddingStatuses.addAll(List.of(503, 200));
        List<Duration> sleeps = new ArrayList<>();
        ModelGateway gateway = gateway(baseUrl, Duration.ofSeconds(5), sleeps);

        assertThat(gateway.embed(List.of("SENTINEL-TEXT-91c2 batch"), RetryProfile.INGESTION))
                .hasSize(1);

        assertThat(embeddingRequests).hasValue(2);
        assertThat(sleeps).containsExactly(Duration.ofMillis(200));
        assertThat(output.getAll())
                .contains("model.embed.retry operation=embedding attempt=1 kind=http_5xx profile=ingestion")
                .doesNotContain("SENTINEL-TEXT-91c2");
    }

    @Test
    void ingestionGivesUpAfterThree503sWithBackoffTwoHundredThenFourHundred(CapturedOutput output) {
        embeddingStatuses.addAll(List.of(503, 503, 503));
        List<Duration> sleeps = new ArrayList<>();
        ModelGateway gateway = gateway(baseUrl, Duration.ofSeconds(5), sleeps);

        assertThatThrownBy(() -> gateway.embed(List.of("SENTINEL-TEXT-91c2 batch"), RetryProfile.INGESTION))
                .isInstanceOfSatisfying(
                        ModelUnavailableException.class,
                        e -> assertThat(e.kind()).isEqualTo(ModelUnavailableException.Kind.HTTP_STATUS))
                .hasMessageContaining("3 attempt(s)");

        assertThat(embeddingRequests).hasValue(3);
        assertThat(sleeps).containsExactly(Duration.ofMillis(200), Duration.ofMillis(400));
        assertThat(output.getAll())
                .contains("model.embed.retry operation=embedding attempt=2 kind=http_5xx profile=ingestion")
                .contains("model.embed.failed operation=embedding kind=http_status profile=ingestion attempts=3")
                .doesNotContain("SENTINEL-TEXT-91c2")
                .doesNotContain("boom");
    }

    @Test
    void ingestionNeverRetries429OrOther4xx() {
        List<Duration> sleeps = new ArrayList<>();
        ModelGateway gateway = gateway(baseUrl, Duration.ofSeconds(5), sleeps);

        embeddingStatuses.add(429);
        assertThatThrownBy(() -> gateway.embed(List.of("batch"), RetryProfile.INGESTION))
                .isInstanceOfSatisfying(
                        ModelUnavailableException.class,
                        e -> assertThat(e.kind()).isEqualTo(ModelUnavailableException.Kind.HTTP_STATUS));
        assertThat(embeddingRequests).hasValue(1);

        embeddingStatuses.add(400);
        assertThatThrownBy(() -> gateway.embed(List.of("batch"), RetryProfile.INGESTION))
                .isInstanceOf(ModelUnavailableException.class);
        assertThat(embeddingRequests).hasValue(2);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void anIngestionReadTimeoutIsNotRetried() {
        embeddingDelayMs = 1_500;
        List<Duration> sleeps = new ArrayList<>();
        ModelGateway gateway = gateway(
                baseUrl,
                Duration.ofSeconds(5),
                sleeps,
                Duration.ofSeconds(5),
                Duration.ofMillis(300),
                Duration.ofSeconds(1));

        assertThatThrownBy(() -> gateway.embed(List.of("batch"), RetryProfile.INGESTION))
                .isInstanceOfSatisfying(
                        ModelUnavailableException.class,
                        e -> assertThat(e.kind()).isEqualTo(ModelUnavailableException.Kind.TIMEOUT));

        assertThat(embeddingRequests).hasValue(1);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void theQueryProfileNeverRetriesA503(CapturedOutput output) {
        List<Duration> sleeps = new ArrayList<>();
        ModelGateway gateway = gateway(baseUrl, Duration.ofSeconds(5), sleeps);

        embeddingStatuses.add(503);
        assertThatThrownBy(() -> gateway.embedQuery("SENTINEL-Q-u3 question"))
                .isInstanceOf(ModelUnavailableException.class);
        assertThat(embeddingRequests).hasValue(1);

        embeddingStatuses.add(503);
        assertThatThrownBy(() -> gateway.embed(List.of("probe"), RetryProfile.QUERY))
                .isInstanceOf(ModelUnavailableException.class);
        assertThat(embeddingRequests).hasValue(2);
        assertThat(sleeps).isEmpty();
        assertThat(output.getAll())
                .contains("model.embed.failed operation=query_embedding kind=http_status profile=query attempts=1")
                .doesNotContain("SENTINEL-Q-u3");
    }

    @Test
    void retryPredicatesFollowTheProfile() {
        RuntimeException refused = new RuntimeException(new java.net.ConnectException("refused"));
        RuntimeException readTimeout = new RuntimeException(new java.net.SocketTimeoutException("Read timed out"));

        assertThat(LmStudioModelGateway.isRetryable(refused, RetryProfile.INGESTION))
                .isTrue();
        assertThat(LmStudioModelGateway.isRetryable(refused, RetryProfile.QUERY))
                .isTrue();
        assertThat(LmStudioModelGateway.isRetryable(readTimeout, RetryProfile.INGESTION))
                .isFalse();
        assertThat(LmStudioModelGateway.isRetryable(new IllegalStateException("parse"), RetryProfile.INGESTION))
                .isFalse();
        assertThat(LmStudioModelGateway.httpStatus(new IllegalStateException("no status")))
                .isEqualTo(-1);
        assertThat(RetryProfile.INGESTION.logValue()).isEqualTo("ingestion");
    }

    @BeforeEach
    void startStub() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        serverThreads = Executors.newCachedThreadPool();
        server.setExecutor(serverThreads);
        server.createContext("/v1/embeddings", this::embeddings);
        server.createContext("/v1/chat/completions", this::chat);
        server.createContext("/v1/models", this::models);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    @AfterEach
    void stopStub() {
        server.stop(0);
        serverThreads.shutdownNow();
        callers.shutdownNow();
    }

    @Test
    void embedsInBatchesOfThirtyTwoAndKeepsOrder() {
        List<Duration> sleeps = new ArrayList<>();
        ModelGateway gateway = gateway(baseUrl, Duration.ofSeconds(5), sleeps);
        List<String> texts = new ArrayList<>();
        for (int i = 0; i < 70; i++) {
            texts.add("text " + i);
        }

        List<float[]> vectors = gateway.embed(texts, RetryProfile.INGESTION);

        assertThat(vectors).hasSize(70);
        assertThat(batchSizes).containsExactly(32, 32, 6);
        // The stub encodes the global position of each text as the vector's first value.
        for (int i = 0; i < 70; i++) {
            assertThat(vectors.get(i)[0]).isEqualTo((float) i);
            assertThat(vectors.get(i)).hasSize(768);
        }
        assertThat(sleeps).isEmpty();
    }

    @Test
    void probeReturnsTheVectorLength() {
        ModelGateway gateway = gateway(baseUrl, Duration.ofSeconds(5), new ArrayList<>());

        assertThat(gateway.probeEmbeddingDimension()).isEqualTo(768);
        assertThat(gateway.embeddingModelName()).isEqualTo("nomic-embed-text-v1.5");
    }

    @Test
    void embedQueryReturnsOneVector() {
        ModelGateway gateway = gateway(baseUrl, Duration.ofSeconds(5), new ArrayList<>());

        float[] vector = gateway.embedQuery("When is the launch?");

        assertThat(vector).hasSize(768);
        assertThat(batchSizes).containsExactly(1);
    }

    @Test
    void embedQueryTimesOutAtItsOwnShortTimeoutNotTheBatchTimeout() {
        embeddingDelayMs = 1_500;
        List<Duration> sleeps = new ArrayList<>();
        ModelGateway gateway = gateway(
                baseUrl,
                Duration.ofSeconds(5),
                sleeps,
                Duration.ofMillis(300),
                Duration.ofSeconds(5),
                Duration.ofSeconds(1));

        long started = System.nanoTime();
        assertThatThrownBy(() -> gateway.embedQuery("question"))
                .isInstanceOfSatisfying(
                        ModelUnavailableException.class,
                        e -> assertThat(e.kind()).isEqualTo(ModelUnavailableException.Kind.TIMEOUT));
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;

        assertThat(elapsedMs).isLessThan(1_400);
        assertThat(embeddingRequests).hasValue(1);
        assertThat(sleeps).isEmpty();
        // The same delay is fine for an ingestion batch, which has its own, longer timeout.
        assertThat(gateway.embed(List.of("document text"), RetryProfile.INGESTION))
                .hasSize(1);
    }

    @Test
    void chatSendsSeparateSystemAndUserMessagesAndReturnsTheReply() {
        ModelGateway gateway = gateway(baseUrl, Duration.ofSeconds(5), new ArrayList<>());

        ChatReply reply = gateway.chat("system rules", "user question");

        assertThat(reply.text()).isEqualTo("The answer [S1].");
        assertThat(reply.finishReason())
                .hasValueSatisfying(reason -> assertThat(reason).isEqualToIgnoringCase("stop"));
        JsonNode messages = chatBodies.get(0).get("messages");
        assertThat(messages).hasSize(2);
        assertThat(messages.get(0).get("role").asText()).isEqualTo("system");
        assertThat(messages.get(1).get("role").asText()).isEqualTo("user");
        assertThat(chatBodies.get(0).get("model").asText()).isEqualTo("qwen2.5-7b-instruct");
        assertThat(authorizationHeaders).containsOnlyNulls();
    }

    @Test
    void finishReasonLengthIsReturned() {
        chatFinishReason = "length";
        ModelGateway gateway = gateway(baseUrl, Duration.ofSeconds(5), new ArrayList<>());

        ChatReply reply = gateway.chat("system", "user");

        assertThat(reply.finishReason())
                .hasValueSatisfying(reason -> assertThat(reason).isEqualToIgnoringCase("length"));
    }

    @Test
    void slowChatTimesOutWithoutAnyRetry() {
        chatDelayMs = 2_000;
        List<Duration> sleeps = new ArrayList<>();
        ModelGateway gateway = gateway(baseUrl, Duration.ofMillis(300), sleeps);

        assertThatThrownBy(() -> gateway.chat("system", "user"))
                .isInstanceOfSatisfying(
                        ModelUnavailableException.class,
                        e -> assertThat(e.kind()).isEqualTo(ModelUnavailableException.Kind.TIMEOUT));

        assertThat(chatRequests).hasValue(1);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void httpErrorStatusIsNotRetriedAndNeverCarriesTheServerMessage() {
        chatStatus = 500;
        List<Duration> sleeps = new ArrayList<>();
        ModelGateway gateway = gateway(baseUrl, Duration.ofSeconds(5), sleeps);

        assertThatThrownBy(() -> gateway.chat("system", "user"))
                .isInstanceOfSatisfying(ModelUnavailableException.class, e -> {
                    assertThat(e.code().name()).isEqualTo("LLM_UNAVAILABLE");
                    assertThat(e.kind()).isEqualTo(ModelUnavailableException.Kind.HTTP_STATUS);
                    assertThat(e.getMessage()).doesNotContain("boom");
                });

        assertThat(chatRequests).hasValue(1);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void unreadableResponseIsMalformed() {
        chatRawBody = "this is not json";
        ModelGateway gateway = gateway(baseUrl, Duration.ofSeconds(5), new ArrayList<>());

        assertThatThrownBy(() -> gateway.chat("system", "user"))
                .isInstanceOfSatisfying(
                        ModelUnavailableException.class,
                        e -> assertThat(e.kind()).isEqualTo(ModelUnavailableException.Kind.MALFORMED));
        assertThat(chatRequests).hasValue(1);
    }

    @Test
    void refusedConnectionIsRetriedTwiceWithCappedBackoffThenFails() throws IOException {
        String closedUrl = "http://127.0.0.1:" + unusedPort() + "/v1";
        List<Duration> sleeps = new ArrayList<>();
        ModelGateway gateway = gateway(closedUrl, Duration.ofSeconds(5), sleeps);

        assertThatThrownBy(() -> gateway.embed(List.of("one text"), RetryProfile.INGESTION))
                .isInstanceOfSatisfying(
                        ModelUnavailableException.class,
                        e -> assertThat(e.kind()).isEqualTo(ModelUnavailableException.Kind.CONNECTION))
                .hasMessageContaining("3 attempt(s)");

        assertThat(sleeps).containsExactly(Duration.ofMillis(200), Duration.ofMillis(400));
    }

    @Test
    void refusedQueryEmbeddingUsesTheSameRetryPolicy() throws IOException {
        String closedUrl = "http://127.0.0.1:" + unusedPort() + "/v1";
        List<Duration> sleeps = new ArrayList<>();
        ModelGateway gateway = gateway(closedUrl, Duration.ofSeconds(5), sleeps);

        assertThatThrownBy(() -> gateway.embedQuery("question"))
                .isInstanceOfSatisfying(
                        ModelUnavailableException.class,
                        e -> assertThat(e.kind()).isEqualTo(ModelUnavailableException.Kind.CONNECTION));

        assertThat(sleeps).containsExactly(Duration.ofMillis(200), Duration.ofMillis(400));
    }

    @Test
    void reachabilityFollowsTheModelListEndpoint() throws IOException {
        assertThat(gateway(baseUrl, Duration.ofSeconds(5), new ArrayList<>()).isReachable())
                .isTrue();
        String closedUrl = "http://127.0.0.1:" + unusedPort() + "/v1";
        assertThat(gateway(closedUrl, Duration.ofSeconds(5), new ArrayList<>()).isReachable())
                .isFalse();
    }

    // --- u4 time-limited reachability probe (BR18.3; reliability-design section 1) --------------------------

    @Test
    void aTimedReachabilityProbeAnswersTrueWhenTheModelListAnswersInTime() {
        ModelGateway gateway = gateway(baseUrl, Duration.ofSeconds(5), new ArrayList<>());

        assertThat(gateway.isReachable(Duration.ofSeconds(2))).isTrue();

        assertThat(modelsRequests).hasValue(1);
        assertThat(authorizationHeaders).containsOnlyNulls();
    }

    @Test
    void aTimedReachabilityProbeThatAnswersAfterTheLimitIsFalseWithinTheLimit() {
        modelsDelayMs = 1_500;
        ModelGateway gateway = gateway(baseUrl, Duration.ofSeconds(5), new ArrayList<>());

        long started = System.nanoTime();
        boolean reachable = gateway.isReachable(Duration.ofMillis(300));
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertThat(reachable).isFalse();
        assertThat(elapsedMs).isLessThan(1_200);
        assertThat(modelsRequests).hasValue(1);
    }

    @Test
    void aTimedReachabilityProbeDoesNotFollowARedirect() throws IOException {
        AtomicInteger elsewhereRequests = new AtomicInteger();
        HttpServer elsewhere = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        elsewhere.createContext("/", exchange -> {
            elsewhereRequests.incrementAndGet();
            respond(exchange, 200, "{\"object\":\"list\",\"data\":[]}");
        });
        elsewhere.start();
        try {
            redirectStatus = 302;
            redirectLocation = "http://localhost:" + elsewhere.getAddress().getPort() + "/v1/models";
            ModelGateway gateway = gateway(baseUrl, Duration.ofSeconds(5), new ArrayList<>());

            assertThat(gateway.isReachable(Duration.ofSeconds(2))).isFalse();

            assertThat(modelsRequests).hasValue(1);
            assertThat(elsewhereRequests).hasValue(0);
        } finally {
            elsewhere.stop(0);
        }
    }

    @Test
    void aTimedReachabilityProbeIsFalseForARefusedConnectionAndForANonSuccessStatus() throws IOException {
        String closedUrl = "http://127.0.0.1:" + unusedPort() + "/v1";
        List<Duration> sleeps = new ArrayList<>();

        assertThat(gateway(closedUrl, Duration.ofSeconds(5), sleeps).isReachable(Duration.ofSeconds(2)))
                .isFalse();

        modelsStatus = 503;
        assertThat(gateway(baseUrl, Duration.ofSeconds(5), sleeps).isReachable(Duration.ofSeconds(2)))
                .isFalse();
        // One request each, never retried.
        assertThat(modelsRequests).hasValue(1);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void aRunningChatCallDoesNotDelayATimedReachabilityProbe() throws Exception {
        chatDelayMs = 1_500;
        ModelGateway gateway = gateway(
                baseUrl,
                Duration.ofSeconds(5),
                new ArrayList<>(),
                Duration.ofSeconds(5),
                Duration.ofSeconds(5),
                Duration.ofSeconds(5));
        CompletableFuture<ChatReply> chat = CompletableFuture.supplyAsync(() -> gateway.chat("s", "slow"), callers);
        awaitChatsInFlight(1);

        long started = System.nanoTime();
        boolean reachable = gateway.isReachable(Duration.ofSeconds(1));
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertThat(reachable).isTrue();
        assertThat(elapsedMs).isLessThan(1_000);
        assertThat(chat.isDone()).isFalse();
        assertThat(chat.get(10, TimeUnit.SECONDS).text()).isEqualTo("The answer [S1].");
    }

    @Test
    void connectionErrorClassificationIgnoresReadTimeouts() {
        assertThat(LmStudioModelGateway.isConnectionError(
                        new RuntimeException(new java.net.ConnectException("Connection refused"))))
                .isTrue();
        assertThat(LmStudioModelGateway.isConnectionError(new java.net.SocketTimeoutException("Connect timed out")))
                .isTrue();
        assertThat(LmStudioModelGateway.isConnectionError(
                        new RuntimeException(new java.net.SocketTimeoutException("Read timed out"))))
                .isFalse();
        assertThat(LmStudioModelGateway.isConnectionError(new IllegalStateException("HTTP 500")))
                .isFalse();
    }

    @Test
    void failureKindsAreClassifiedFromTheCauseChain() {
        assertThat(LmStudioModelGateway.classify(new RuntimeException(new java.net.ConnectException("refused"))))
                .isEqualTo(ModelUnavailableException.Kind.CONNECTION);
        assertThat(LmStudioModelGateway.classify(
                        new RuntimeException(new java.net.SocketTimeoutException("Read timed out"))))
                .isEqualTo(ModelUnavailableException.Kind.TIMEOUT);
        assertThat(LmStudioModelGateway.classify(new RuntimeException(new java.io.InterruptedIOException("timeout"))))
                .isEqualTo(ModelUnavailableException.Kind.TIMEOUT);
        assertThat(LmStudioModelGateway.classify(new IllegalStateException("cannot parse")))
                .isEqualTo(ModelUnavailableException.Kind.MALFORMED);
    }

    @Test
    void twoConcurrentChatsRunOneAtATimeAndBothSucceed() throws Exception {
        chatDelayMs = 400;
        ModelGateway gateway = gateway(
                baseUrl,
                Duration.ofSeconds(5),
                new ArrayList<>(),
                Duration.ofSeconds(5),
                Duration.ofSeconds(5),
                Duration.ofSeconds(5));

        CompletableFuture<ChatReply> first = CompletableFuture.supplyAsync(() -> gateway.chat("s", "first"), callers);
        CompletableFuture<ChatReply> second = CompletableFuture.supplyAsync(() -> gateway.chat("s", "second"), callers);

        assertThat(first.get(10, TimeUnit.SECONDS).text()).isEqualTo("The answer [S1].");
        assertThat(second.get(10, TimeUnit.SECONDS).text()).isEqualTo("The answer [S1].");
        assertThat(chatRequests).hasValue(2);
        assertThat(maxChatsInFlight).hasValue(1);
    }

    @Test
    void aWaitingChatGetsBusyAfterTheQueueWaitWithoutCallingTheModel() throws Exception {
        chatDelayMs = 1_500;
        ModelGateway gateway = gateway(
                baseUrl,
                Duration.ofSeconds(5),
                new ArrayList<>(),
                Duration.ofSeconds(5),
                Duration.ofSeconds(5),
                Duration.ofMillis(100));
        CompletableFuture<ChatReply> holder = CompletableFuture.supplyAsync(() -> gateway.chat("s", "holder"), callers);
        awaitChatsInFlight(1);

        long started = System.nanoTime();
        assertThatThrownBy(() -> gateway.chat("s", "waiting"))
                .isInstanceOfSatisfying(
                        ModelBusyException.class,
                        e -> assertThat(e.code().name()).isEqualTo("LLM_BUSY"));
        long waitedMs = (System.nanoTime() - started) / 1_000_000;

        assertThat(waitedMs).isLessThan(1_000);
        assertThat(chatRequests).hasValue(1);
        assertThat(holder.get(10, TimeUnit.SECONDS).text()).isEqualTo("The answer [S1].");
    }

    @Test
    void thePermitIsReleasedAfterAChatTimeout() {
        chatDelayMs = 2_000;
        ModelGateway gateway = gateway(
                baseUrl,
                Duration.ofMillis(300),
                new ArrayList<>(),
                Duration.ofSeconds(5),
                Duration.ofSeconds(5),
                Duration.ofMillis(100));

        assertThatThrownBy(() -> gateway.chat("s", "times out")).isInstanceOf(ModelUnavailableException.class);
        chatDelayMs = 0;

        assertThat(gateway.chat("s", "next").text()).isEqualTo("The answer [S1].");
    }

    @Test
    void waitingChatsAreServedInArrivalOrder() throws Exception {
        chatDelayMs = 300;
        ModelGateway gateway = gateway(
                baseUrl,
                Duration.ofSeconds(5),
                new ArrayList<>(),
                Duration.ofSeconds(5),
                Duration.ofSeconds(5),
                Duration.ofSeconds(10));
        List<CompletableFuture<ChatReply>> calls = new ArrayList<>();
        calls.add(CompletableFuture.supplyAsync(() -> gateway.chat("s", "q0"), callers));
        awaitChatsInFlight(1);
        for (int i = 1; i <= 3; i++) {
            String question = "q" + i;
            calls.add(CompletableFuture.supplyAsync(() -> gateway.chat("s", question), callers));
            Thread.sleep(60);
        }

        for (CompletableFuture<ChatReply> call : calls) {
            call.get(10, TimeUnit.SECONDS);
        }

        assertThat(chatArrivals).containsExactly("q0", "q1", "q2", "q3");
        assertThat(maxChatsInFlight).hasValue(1);
    }

    @Test
    void anInterruptWhileWaitingIsBusyAndTheFlagIsRestored() {
        ModelGateway gateway = gateway(baseUrl, Duration.ofSeconds(5), new ArrayList<>());

        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> gateway.chat("s", "interrupted")).isInstanceOf(ModelBusyException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        assertThat(chatRequests).hasValue(0);
    }

    @Test
    void redirectsToAnotherHostAreNeverFollowed() throws IOException {
        AtomicInteger elsewhereRequests = new AtomicInteger();
        List<String> elsewhereBodies = new CopyOnWriteArrayList<>();
        HttpServer elsewhere = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        elsewhere.createContext("/", exchange -> {
            elsewhereRequests.incrementAndGet();
            elsewhereBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 200, "{}");
        });
        elsewhere.start();
        try {
            // A different host name and port from the configured 127.0.0.1 base URL.
            String target = "http://localhost:" + elsewhere.getAddress().getPort();
            List<Duration> sleeps = new ArrayList<>();
            ModelGateway gateway = gateway(baseUrl, Duration.ofSeconds(5), sleeps);

            redirectStatus = 302;
            redirectLocation = target + "/v1/chat/completions";
            assertThatThrownBy(() -> gateway.chat("system", "secret question"))
                    .isInstanceOfSatisfying(ModelUnavailableException.class, e -> {
                        assertThat(e.code().name()).isEqualTo("LLM_UNAVAILABLE");
                        assertThat(e.kind()).isEqualTo(ModelUnavailableException.Kind.HTTP_STATUS);
                    });

            // 307 keeps the method and the body, so following it would re-send document text.
            redirectStatus = 307;
            redirectLocation = target + "/v1/embeddings";
            assertThatThrownBy(() -> gateway.embed(List.of("secret document text"), RetryProfile.INGESTION))
                    .isInstanceOf(ModelUnavailableException.class);

            assertThat(chatRequests).hasValue(1);
            assertThat(embeddingRequests).hasValue(1);
            assertThat(elsewhereRequests).hasValue(0);
            assertThat(elsewhereBodies).isEmpty();
            assertThat(sleeps).isEmpty();
        } finally {
            elsewhere.stop(0);
        }
    }

    @Test
    void theTransportIsBuiltWithRedirectsOff() {
        try (NoRedirectHttpClient client = new NoRedirectHttpClient(com.openai.core.Timeout.builder()
                .connect(Duration.ofSeconds(1))
                .read(Duration.ofSeconds(1))
                .write(Duration.ofSeconds(1))
                .request(Duration.ofSeconds(2))
                .build())) {
            assertThat(client.followsRedirects()).isFalse();
        }
    }

    @Test
    void chatReplyNeverPrintsItsText() {
        ChatReply reply = new ChatReply("secret reply text", Optional.of("stop"));

        assertThat(reply.toString()).doesNotContain("secret").contains("stop");
        assertThat(new ChatReply("x", Optional.of(" ")).finishReason()).isEmpty();
        assertThat(new ChatReply("x", null).finishReason()).isEmpty();
    }

    private ModelGateway gateway(String url, Duration chatTimeout, List<Duration> sleeps) {
        return gateway(url, chatTimeout, sleeps, Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(20));
    }

    private ModelGateway gateway(
            String url,
            Duration chatTimeout,
            List<Duration> sleeps,
            Duration queryEmbeddingTimeout,
            Duration embeddingTimeout,
            Duration chatQueueWait) {
        ModelGatewayProperties properties = new ModelGatewayProperties(
                url,
                url,
                "qwen2.5-7b-instruct",
                "nomic-embed-text-v1.5",
                768,
                List.of("127.0.0.1", "localhost"),
                Duration.ofSeconds(2),
                chatTimeout,
                embeddingTimeout,
                2,
                Duration.ofMillis(200),
                Duration.ofMillis(400),
                32,
                queryEmbeddingTimeout,
                chatQueueWait);
        return new LmStudioModelGateway(properties, ModelEndpointGuard.check(properties), sleeps::add);
    }

    private void awaitChatsInFlight(int expected) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (chatsInFlight.get() < expected && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(chatsInFlight.get()).isGreaterThanOrEqualTo(expected);
    }

    private boolean redirected(HttpExchange exchange) throws IOException {
        if (redirectStatus == 0) {
            return false;
        }
        exchange.getRequestBody().readAllBytes();
        exchange.getResponseHeaders().add("Location", redirectLocation);
        respond(exchange, redirectStatus, "");
        return true;
    }

    private void embeddings(HttpExchange exchange) throws IOException {
        if (redirectStatus != 0) {
            embeddingRequests.incrementAndGet();
            redirected(exchange);
            return;
        }
        Integer scripted = embeddingStatuses.poll();
        if (scripted != null && scripted != 200) {
            embeddingRequests.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            respond(exchange, scripted, "{\"error\":{\"message\":\"boom\",\"type\":\"server_error\"}}");
            return;
        }
        int requestNumber = embeddingRequests.getAndIncrement();
        JsonNode body = JSON.readTree(exchange.getRequestBody());
        JsonNode input = body.get("input");
        int count = input.isArray() ? input.size() : 1;
        batchSizes.add(count);
        pause(embeddingDelayMs);
        boolean base64 = body.has("encoding_format")
                && "base64".equals(body.get("encoding_format").asText());
        int offset = 0;
        for (int i = 0; i < requestNumber && i < batchSizes.size(); i++) {
            offset += batchSizes.get(i);
        }
        StringBuilder data = new StringBuilder();
        for (int i = 0; i < count; i++) {
            float[] vector = new float[768];
            vector[0] = offset + i;
            vector[1] = 1f;
            if (i > 0) {
                data.append(',');
            }
            data.append("{\"object\":\"embedding\",\"index\":")
                    .append(i)
                    .append(",\"embedding\":")
                    .append(base64 ? '"' + encode(vector) + '"' : floats(vector))
                    .append('}');
        }
        respond(
                exchange,
                200,
                "{\"object\":\"list\",\"data\":[" + data
                        + "],\"model\":\"nomic-embed-text-v1.5\",\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}");
    }

    private void models(HttpExchange exchange) throws IOException {
        modelsRequests.incrementAndGet();
        authorizationHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
        pause(modelsDelayMs);
        if (redirected(exchange)) {
            return;
        }
        respond(exchange, modelsStatus, "{\"object\":\"list\",\"data\":[]}");
    }

    private void chat(HttpExchange exchange) throws IOException {
        chatRequests.incrementAndGet();
        if (redirected(exchange)) {
            return;
        }
        int inFlight = chatsInFlight.incrementAndGet();
        maxChatsInFlight.accumulateAndGet(inFlight, Math::max);
        try {
            authorizationHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
            JsonNode body = JSON.readTree(exchange.getRequestBody());
            chatBodies.add(body);
            chatArrivals.add(body.get("messages").get(1).get("content").asText());
            pause(chatDelayMs);
            if (chatStatus != 200) {
                respond(exchange, chatStatus, "{\"error\":{\"message\":\"boom\",\"type\":\"server_error\"}}");
                return;
            }
            if (chatRawBody != null) {
                respond(exchange, 200, chatRawBody);
                return;
            }
            respond(exchange, 200, """
                    {"id":"chatcmpl-1","object":"chat.completion","created":1700000000,"model":"qwen2.5-7b-instruct",
                     "choices":[{"index":0,"message":{"role":"assistant","content":"The answer [S1]."},
                     "finish_reason":"%s","logprobs":null}],
                     "usage":{"prompt_tokens":10,"completion_tokens":4,"total_tokens":14}}
                    """.formatted(chatFinishReason));
        } finally {
            chatsInFlight.decrementAndGet();
        }
    }

    private static void pause(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        try {
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        } catch (IOException clientGone) {
            // The client timed out and closed the connection: expected in the timeout tests.
        } finally {
            exchange.close();
        }
    }

    private static String floats(float[] vector) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vector[i]);
        }
        return sb.append(']').toString();
    }

    private static String encode(float[] vector) {
        ByteBuffer buffer = ByteBuffer.allocate(vector.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (float v : vector) {
            buffer.putFloat(v);
        }
        return Base64.getEncoder().encodeToString(buffer.array());
    }

    private static int unusedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }
}
