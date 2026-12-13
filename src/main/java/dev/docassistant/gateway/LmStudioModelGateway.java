package dev.docassistant.gateway;

import com.openai.client.OpenAIClient;
import com.openai.client.OpenAIClientAsync;
import com.openai.client.OpenAIClientAsyncImpl;
import com.openai.client.OpenAIClientImpl;
import com.openai.core.ClientOptions;
import com.openai.core.RequestOptions;
import com.openai.core.Timeout;
import com.openai.errors.OpenAIIoException;
import com.openai.errors.OpenAIServiceException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;

/**
 * {@link ModelGateway} for LM Studio's OpenAI-compatible server, built on Spring AI 2.0's OpenAI
 * models (which use the official OpenAI Java SDK underneath).
 *
 * <ul>
 *   <li>Both clients are built here, and only from {@link ModelEndpointGuard}-validated URLs; the SDK
 *       never sees a missing base URL, so it can never fall back to a cloud address (NFR2.1).
 *   <li>Chat, ingestion embeddings and question embeddings use separate HTTP clients with their own read
 *       timeouts (NFR12.1, NFR12.2, NFR12.6).
 *   <li>At most one chat call runs at a time: a fair one-permit semaphore queues callers in arrival order
 *       for up to {@code chatQueueWait}, then fails with {@link ModelBusyException} (u2 reliability-design
 *       section 2).
 *   <li>Every failure carries a typed {@link ModelUnavailableException.Kind} and a fixed message.
 *   <li>The SDK's own retries are switched off. This class retries with capped exponential backoff by
 *       {@link RetryProfile}: connection errors (refused, no route, connect timeout) always, HTTP 5xx only
 *       for ingestion batches. Read timeouts, HTTP 429, other statuses and malformed replies are never
 *       retried (NFR12.4; u3 BR13.6, NFR12.11-NFR12.13).
 *   <li>LM Studio needs no key, so no {@code Authorization} header is sent.
 *   <li>The HTTP transport ({@link NoRedirectHttpClient}) never follows a redirect, so a 3xx can
 *       never carry a request body to a host outside the allow-list; it fails as a typed {@link
 *       ModelUnavailableException} instead.
 * </ul>
 *
 * Log lines carry operation names, counts and durations only, never texts (NFR8.1).
 */
final class LmStudioModelGateway implements ModelGateway {

    private static final Logger LOG = LoggerFactory.getLogger(LmStudioModelGateway.class);
    private static final String PROBE_TEXT = "embedding dimension probe";
    private static final String UNUSED_API_KEY = "lm-studio-needs-no-key";

    /** Sleeps between retries; replaceable in tests. */
    @FunctionalInterface
    interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    private final ModelGatewayProperties properties;
    private final OpenAIClient chatClient;
    private final OpenAiChatModel chatModel;
    private final OpenAiEmbeddingModel embeddingModel;
    private final OpenAiEmbeddingModel queryEmbeddingModel;
    private final Sleeper sleeper;

    /** One chat at a time, served in arrival order (u2 reliability-design section 2). */
    private final Semaphore chatPermit = new Semaphore(1, true);

    LmStudioModelGateway(ModelGatewayProperties properties, ModelEndpointGuard.Endpoints endpoints) {
        this(properties, endpoints, duration -> Thread.sleep(duration.toMillis()));
    }

    LmStudioModelGateway(ModelGatewayProperties properties, ModelEndpointGuard.Endpoints endpoints, Sleeper sleeper) {
        this.properties = properties;
        this.sleeper = sleeper;

        ClientOptions chatOptions = clientOptions(endpoints.chat(), properties.chatTimeout());
        this.chatClient = new OpenAIClientImpl(chatOptions);
        OpenAIClientAsync chatClientAsync = new OpenAIClientAsyncImpl(chatOptions);
        this.chatModel = OpenAiChatModel.builder()
                .openAiClient(chatClient)
                .openAiClientAsync(chatClientAsync)
                .options(OpenAiChatOptions.builder()
                        .baseUrl(endpoints.chat().toString())
                        .model(properties.chatModel())
                        .temperature(0.0)
                        .maxRetries(0)
                        .build())
                .build();

        this.embeddingModel = embeddingModel(endpoints.embedding(), properties.embeddingTimeout());
        this.queryEmbeddingModel = embeddingModel(endpoints.embedding(), properties.queryEmbeddingTimeout());
    }

    private OpenAiEmbeddingModel embeddingModel(URI baseUrl, Duration readTimeout) {
        return OpenAiEmbeddingModel.builder()
                .openAiClient(new OpenAIClientImpl(clientOptions(baseUrl, readTimeout)))
                .options(OpenAiEmbeddingOptions.builder()
                        .baseUrl(baseUrl.toString())
                        .model(properties.embeddingModel())
                        .maxRetries(0)
                        .build())
                .build();
    }

    private ClientOptions clientOptions(URI baseUrl, Duration readTimeout) {
        Timeout timeout = Timeout.builder()
                .connect(properties.connectTimeout())
                .read(readTimeout)
                .write(readTimeout)
                .request(readTimeout.plus(properties.connectTimeout()))
                .build();
        return ClientOptions.builder()
                .httpClient(new NoRedirectHttpClient(timeout))
                .baseUrl(baseUrl.toString())
                .apiKey(UNUSED_API_KEY)
                .timeout(timeout)
                .maxRetries(0)
                .build();
    }

    @Override
    public List<float[]> embed(List<String> texts, RetryProfile profile) {
        Objects.requireNonNull(profile, "profile");
        List<float[]> vectors = new ArrayList<>(texts.size());
        int batchSize = properties.embeddingBatchSize();
        for (int from = 0; from < texts.size(); from += batchSize) {
            List<String> batch = texts.subList(from, Math.min(from + batchSize, texts.size()));
            List<float[]> batchVectors = withRetry("embedding", profile, () -> embeddingModel.embed(batch));
            if (batchVectors == null || batchVectors.size() != batch.size()) {
                throw new ModelUnavailableException(
                        ModelUnavailableException.Kind.MALFORMED,
                        "Embedding model returned " + (batchVectors == null ? 0 : batchVectors.size()) + " vectors for "
                                + batch.size() + " texts",
                        null);
            }
            vectors.addAll(batchVectors);
        }
        return vectors;
    }

    @Override
    public float[] embedQuery(String text) {
        float[] vector = withRetry("query_embedding", RetryProfile.QUERY, () -> queryEmbeddingModel.embed(text));
        if (vector == null || vector.length == 0) {
            throw new ModelUnavailableException(
                    ModelUnavailableException.Kind.MALFORMED, "Embedding model returned no vector", null);
        }
        return vector;
    }

    /**
     * Waits up to {@code chatQueueWait} for the single fair chat permit, then runs the call; the chat read
     * timeout therefore starts only once the permit is held. The permit is released on every path.
     */
    @Override
    public ChatReply chat(String systemPrompt, String userPrompt) {
        long waitStarted = System.nanoTime();
        boolean acquired;
        try {
            acquired = chatPermit.tryAcquire(properties.chatQueueWait().toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            LOG.warn("model.chat.busy reason=interrupted waitMs={}", elapsedMs(waitStarted));
            throw new ModelBusyException("Interrupted while waiting for the chat model");
        }
        if (!acquired) {
            LOG.warn("model.chat.busy reason=queue_wait_exceeded waitMs={}", elapsedMs(waitStarted));
            throw new ModelBusyException("The chat model stayed busy for the whole queue wait");
        }
        try {
            LOG.debug("model.chat.permit waitMs={}", elapsedMs(waitStarted));
            return callChat(systemPrompt, userPrompt);
        } finally {
            chatPermit.release();
        }
    }

    private ChatReply callChat(String systemPrompt, String userPrompt) {
        Prompt prompt = new Prompt(List.of(new SystemMessage(systemPrompt), new UserMessage(userPrompt)));
        ChatResponse response = withRetry("chat", RetryProfile.QUERY, () -> chatModel.call(prompt));
        if (response == null
                || response.getResult() == null
                || response.getResult().getOutput() == null
                || response.getResult().getOutput().getText() == null) {
            throw new ModelUnavailableException(
                    ModelUnavailableException.Kind.MALFORMED, "Chat model returned no answer", null);
        }
        Generation result = response.getResult();
        String finishReason =
                result.getMetadata() == null ? null : result.getMetadata().getFinishReason();
        return new ChatReply(result.getOutput().getText(), Optional.ofNullable(finishReason));
    }

    @Override
    public int probeEmbeddingDimension() {
        return embed(List.of(PROBE_TEXT), RetryProfile.QUERY).get(0).length;
    }

    @Override
    public boolean isReachable() {
        try {
            chatClient.models().list();
            return true;
        } catch (RuntimeException e) {
            LOG.debug("model.unreachable error={}", e.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * One request to the validated chat base URL plus {@code /models}, through the same no-redirect transport,
     * with {@code timeout} set on that single request as the connect, read, write and total limit. It never
     * takes the chat permit and never retries, so a running chat call cannot delay it and it cannot pile up
     * (u4 reliability-design section 1). Any exception or non-2xx status is {@code false}.
     */
    @Override
    public boolean isReachable(Duration timeout) {
        Objects.requireNonNull(timeout, "timeout");
        Timeout limit = Timeout.builder()
                .connect(timeout)
                .read(timeout)
                .write(timeout)
                .request(timeout)
                .build();
        try {
            chatClient.models().list(RequestOptions.builder().timeout(limit).build());
            return true;
        } catch (RuntimeException e) {
            LOG.debug("model.unreachable error={}", e.getClass().getSimpleName());
            return false;
        }
    }

    @Override
    public String embeddingModelName() {
        return properties.embeddingModel();
    }

    /**
     * Runs the call, retrying what the profile allows with capped exponential backoff. Embedding calls log
     * {@code model.embed.retry} and {@code model.embed.failed}; chat calls keep {@code model.call.*}. Only
     * the operation, counts, kinds, the profile and the error class name are logged.
     */
    private <T> T withRetry(String operation, RetryProfile profile, Supplier<T> call) {
        String event = operation.equals("chat") ? "model.call" : "model.embed";
        int attempt = 0;
        while (true) {
            long started = System.nanoTime();
            try {
                T result = call.get();
                LOG.debug(
                        "model.call operation={} attempt={} durationMs={}", operation, attempt + 1, elapsedMs(started));
                return result;
            } catch (RuntimeException e) {
                if (!isRetryable(e, profile) || attempt >= properties.maxRetries()) {
                    ModelUnavailableException.Kind kind = classify(e);
                    LOG.warn(
                            "{}.failed operation={} kind={} profile={} attempts={} error={} durationMs={}",
                            event,
                            operation,
                            kind.logValue(),
                            profile.logValue(),
                            attempt + 1,
                            rootCause(e).getClass().getSimpleName(),
                            elapsedMs(started));
                    throw new ModelUnavailableException(
                            kind, "The " + operation + " model call failed after " + (attempt + 1) + " attempt(s)", e);
                }
                Duration backoff = backoff(attempt);
                LOG.warn(
                        "{}.retry operation={} attempt={} kind={} profile={} backoffMs={}",
                        event,
                        operation,
                        attempt + 1,
                        isConnectionError(e) ? "connection" : "http_5xx",
                        profile.logValue(),
                        backoff.toMillis());
                pause(operation, backoff, e);
                attempt++;
            }
        }
    }

    /**
     * Whether a failed call may be retried under the profile: connection errors always; HTTP 5xx only for
     * {@link RetryProfile#INGESTION}. HTTP 429, other statuses, timeouts and malformed replies never.
     */
    static boolean isRetryable(Throwable error, RetryProfile profile) {
        if (isConnectionError(error)) {
            return true;
        }
        if (profile != RetryProfile.INGESTION) {
            return false;
        }
        int status = httpStatus(error);
        return status >= 500 && status <= 599;
    }

    /** The HTTP status of the first service exception in the cause chain, or -1. */
    static int httpStatus(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof OpenAIServiceException service) {
                return service.statusCode();
            }
        }
        return -1;
    }

    private void pause(String operation, Duration backoff, RuntimeException cause) {
        try {
            sleeper.sleep(backoff);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ModelUnavailableException(
                    ModelUnavailableException.Kind.CONNECTION,
                    "Interrupted while retrying the " + operation + " model call",
                    cause);
        }
    }

    /** The failure kind of a call that will not be retried (u2 reliability-design section 1). */
    static ModelUnavailableException.Kind classify(Throwable error) {
        if (isConnectionError(error)) {
            return ModelUnavailableException.Kind.CONNECTION;
        }
        for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof OpenAIServiceException) {
                return ModelUnavailableException.Kind.HTTP_STATUS;
            }
            if (t instanceof SocketTimeoutException || t instanceof InterruptedIOException) {
                return ModelUnavailableException.Kind.TIMEOUT;
            }
            if (t instanceof ConnectException || t instanceof NoRouteToHostException) {
                return ModelUnavailableException.Kind.CONNECTION;
            }
        }
        for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof OpenAIIoException) {
                return ModelUnavailableException.Kind.CONNECTION;
            }
        }
        return ModelUnavailableException.Kind.MALFORMED;
    }

    Duration backoff(int attempt) {
        Duration delay = properties.initialBackoff().multipliedBy(1L << Math.min(attempt, 20));
        return delay.compareTo(properties.maxBackoff()) > 0 ? properties.maxBackoff() : delay;
    }

    /** Connection refused, no route, or a connect timeout. Read timeouts are not connection errors. */
    static boolean isConnectionError(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof ConnectException || t instanceof NoRouteToHostException) {
                return true;
            }
            if (t instanceof SocketTimeoutException || t instanceof InterruptedIOException) {
                String message = t.getMessage() == null ? "" : t.getMessage().toLowerCase(Locale.ROOT);
                if (message.contains("connect")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Throwable rootCause(Throwable error) {
        Throwable t = error;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t;
    }

    private static long elapsedMs(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }
}
