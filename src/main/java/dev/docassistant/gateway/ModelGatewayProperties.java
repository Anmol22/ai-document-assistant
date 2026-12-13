package dev.docassistant.gateway;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Model gateway settings, bound from the environment (NFR11.1). The base URLs and model names have no
 * default; {@link ModelEndpointGuard} refuses to start without them (BR5.1, BR5.2).
 *
 * @param chatBaseUrl OpenAI-compatible base URL of the chat model, e.g. {@code http://localhost:1234/v1}
 * @param embeddingBaseUrl OpenAI-compatible base URL of the embedding model
 * @param chatModel chat model name as LM Studio lists it
 * @param embeddingModel embedding model name; stored on every chunk (BR3.2)
 * @param embeddingDimension the pinned embedding dimension (checked at startup, BR5.4)
 * @param allowedHosts hosts the base URLs may point at (exact, case-insensitive match)
 * @param connectTimeout connect timeout for both clients (NFR12.1)
 * @param chatTimeout read timeout of a chat call (NFR12.2, ADR-008)
 * @param embeddingTimeout read timeout of one embedding batch (NFR12.2, ADR-008)
 * @param maxRetries retries of connection errors only (NFR12.4)
 * @param initialBackoff first retry delay; doubles per retry, capped at {@code maxBackoff}
 * @param maxBackoff the backoff cap
 * @param embeddingBatchSize texts per embedding request (NFR6.3)
 * @param queryEmbeddingTimeout read timeout of a question's embedding call, on its own client
 *     (NFR12.6, u2 performance-design section 4)
 * @param chatQueueWait how long a question waits for the single chat permit before {@link
 *     ModelBusyException} (u2 reliability-design section 2)
 */
@ConfigurationProperties("gateway")
public record ModelGatewayProperties(
        String chatBaseUrl,
        String embeddingBaseUrl,
        String chatModel,
        String embeddingModel,
        @DefaultValue("768") int embeddingDimension,

        @DefaultValue({"localhost", "127.0.0.1", "host.docker.internal"})
        List<String> allowedHosts,

        @DefaultValue("5s") Duration connectTimeout,
        @DefaultValue("30s") Duration chatTimeout,
        @DefaultValue("60s") Duration embeddingTimeout,
        @DefaultValue("2") int maxRetries,
        @DefaultValue("200ms") Duration initialBackoff,
        @DefaultValue("400ms") Duration maxBackoff,
        @DefaultValue("32") int embeddingBatchSize,
        @DefaultValue("10s") Duration queryEmbeddingTimeout,
        @DefaultValue("20s") Duration chatQueueWait) {

    public ModelGatewayProperties {
        allowedHosts = allowedHosts == null ? List.of() : List.copyOf(allowedHosts);
        requirePositive(connectTimeout, "gateway.connect-timeout");
        requirePositive(chatTimeout, "gateway.chat-timeout");
        requirePositive(embeddingTimeout, "gateway.embedding-timeout");
        requirePositive(queryEmbeddingTimeout, "gateway.query-embedding-timeout");
        if (chatQueueWait == null || chatQueueWait.isNegative()) {
            throw new IllegalArgumentException("gateway.chat-queue-wait must be >= 0");
        }
        if (maxRetries < 0) {
            throw new IllegalArgumentException("gateway.max-retries must be >= 0");
        }
        if (embeddingBatchSize < 1) {
            throw new IllegalArgumentException("gateway.embedding-batch-size must be >= 1");
        }
        if (embeddingDimension < 1) {
            throw new IllegalArgumentException("gateway.embedding-dimension must be >= 1");
        }
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(name + " must be > 0");
        }
    }
}
