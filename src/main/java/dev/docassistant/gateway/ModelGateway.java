package dev.docassistant.gateway;

import java.time.Duration;
import java.util.List;

/**
 * The only way out of the service to a model (contract C3, BR5.6). Every chat and embedding call goes
 * through this interface; its implementation is built only from validated, allow-listed base URLs.
 */
public interface ModelGateway {

    /**
     * Embeds the texts, in order, on the ingestion client (60 s read timeout), at most {@code
     * gateway.embedding-batch-size} texts per request. Failures are retried as the {@code profile} says;
     * timeouts, HTTP 429, other 4xx statuses and malformed replies never are (u3 BR13.6, contract C5).
     *
     * @throws ModelUnavailableException when the embedding model cannot serve the call
     */
    List<float[]> embed(List<String> texts, RetryProfile profile);

    /**
     * Embeds one question on its own client with the short query-embedding read timeout (NFR12.6), with the
     * {@link RetryProfile#QUERY} profile: connection errors only.
     *
     * @throws ModelUnavailableException when the embedding model cannot serve the call
     */
    float[] embedQuery(String text);

    /**
     * Runs one chat completion with a separate system message. At most one chat runs at a time; a caller
     * waits up to the configured queue wait for its turn, in arrival order.
     *
     * @throws ModelBusyException when the turn did not come within the queue wait
     * @throws ModelUnavailableException when the chat model cannot serve the call
     */
    ChatReply chat(String systemPrompt, String userPrompt);

    /** Embeds a fixed probe text and returns the vector length (startup check, BR5.4). */
    int probeEmbeddingDimension();

    /** Whether the chat endpoint answers its model list. Never retried. */
    boolean isReachable();

    /**
     * Whether the chat endpoint answers its model list within {@code timeout} (u4, an additive change to
     * contract C3). One request with its own time limit; no chat slot, no retry, no redirect. Any failure,
     * timeout or non-2xx status is {@code false}. Used by the health probe.
     */
    boolean isReachable(Duration timeout);

    /** The configured embedding model name, stored with every chunk (BR3.2). */
    String embeddingModelName();
}
