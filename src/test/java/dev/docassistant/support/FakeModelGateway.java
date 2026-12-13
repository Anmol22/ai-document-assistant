package dev.docassistant.support;

import dev.docassistant.gateway.ChatReply;
import dev.docassistant.gateway.ModelGateway;
import dev.docassistant.gateway.ModelUnavailableException;
import dev.docassistant.gateway.RetryProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Deterministic stand-in for LM Studio. Embeddings are normalised bag-of-words vectors of length 768, so
 * texts sharing words are close; chat returns a scripted {@link ChatReply}. Any text containing {@link
 * #FAIL_EMBEDDING_MARKER} makes {@link #embed} throw, to drive the failing-ingestion path. Every call kind
 * is counted, so tests can assert how many model calls an outcome made (u2 performance-design section 1).
 *
 * <p>u3: every {@link #embed} call records its retry profile and its texts, and runs a per-call {@link EmbedHook}
 * first, so a test can block a batch on a latch, fail one call, or count calls per document.
 */
public class FakeModelGateway implements ModelGateway {

    public static final int DIMENSION = 768;
    public static final String FAIL_EMBEDDING_MARKER = "FAILEMBEDDINGMARKER";
    public static final String MODEL_NAME = "nomic-embed-text-v1.5";
    private static final String DEFAULT_REPLY = "Grounded answer [S1].";

    /** Runs before an {@link #embed} call returns its vectors; may block or throw. {@code call} counts from 1. */
    @FunctionalInterface
    public interface EmbedHook {
        void beforeEmbed(int call, List<String> texts) throws Exception;
    }

    private final AtomicInteger embedCalls = new AtomicInteger();
    private final AtomicInteger embedQueryCalls = new AtomicInteger();
    private final AtomicInteger chatCalls = new AtomicInteger();
    private final List<RetryProfile> embedProfiles = new CopyOnWriteArrayList<>();
    private final List<List<String>> embedInputs = new CopyOnWriteArrayList<>();
    private volatile int dimension = DIMENSION;
    private volatile Function<String, float[]> queryEmbedding = text -> vector(text, dimension);
    private volatile BiFunction<String, String, ChatReply> chatReply =
            (system, user) -> new ChatReply(DEFAULT_REPLY, Optional.of("stop"));
    private volatile Supplier<? extends RuntimeException> failure;
    private volatile EmbedHook embedHook = (call, texts) -> {};
    private volatile Boolean reachable;

    @Override
    public List<float[]> embed(List<String> texts, RetryProfile profile) {
        int call = embedCalls.incrementAndGet();
        embedProfiles.add(profile);
        embedInputs.add(List.copyOf(texts));
        throwIfFailing();
        runHook(call, texts);
        List<float[]> vectors = new ArrayList<>(texts.size());
        for (String text : texts) {
            if (text.contains(FAIL_EMBEDDING_MARKER)) {
                throw new ModelUnavailableException("fake embedding failure", null);
            }
            vectors.add(vector(text, dimension));
        }
        return vectors;
    }

    private void runHook(int call, List<String> texts) {
        try {
            embedHook.beforeEmbed(call, texts);
        } catch (RuntimeException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("fake embedding interrupted", e);
        } catch (Exception e) {
            throw new IllegalStateException("fake embedding hook failed", e);
        }
    }

    @Override
    public float[] embedQuery(String text) {
        embedQueryCalls.incrementAndGet();
        throwIfFailing();
        return queryEmbedding.apply(text);
    }

    @Override
    public ChatReply chat(String systemPrompt, String userPrompt) {
        chatCalls.incrementAndGet();
        throwIfFailing();
        return chatReply.apply(systemPrompt, userPrompt);
    }

    @Override
    public int probeEmbeddingDimension() {
        return dimension;
    }

    @Override
    public boolean isReachable() {
        return reachable == null ? failure == null : reachable;
    }

    @Override
    public boolean isReachable(java.time.Duration timeout) {
        return reachable == null ? failure == null : reachable;
    }

    /** Overrides what both reachability methods answer; {@code null} goes back to "reachable unless failing". */
    public void reachable(Boolean reachable) {
        this.reachable = reachable;
    }

    @Override
    public String embeddingModelName() {
        return MODEL_NAME;
    }

    /** Ingestion embedding calls ({@link #embed}). */
    public int embedCalls() {
        return embedCalls.get();
    }

    /** The retry profile of every {@link #embed} call, in call order. */
    public List<RetryProfile> embedProfiles() {
        return List.copyOf(embedProfiles);
    }

    /** The texts of every {@link #embed} call, in call order. */
    public List<List<String>> embedInputs() {
        return List.copyOf(embedInputs);
    }

    /** {@link #embed} calls whose texts mention the given word. */
    public long embedCallsMentioning(String word) {
        return embedInputs.stream()
                .filter(texts -> texts.stream().anyMatch(text -> text.contains(word)))
                .count();
    }

    /** Question embedding calls ({@link #embedQuery}). */
    public int embedQueryCalls() {
        return embedQueryCalls.get();
    }

    public int chatCalls() {
        return chatCalls.get();
    }

    /** Runs before every {@link #embed} call returns (block on a latch, throw, count). */
    public void onEmbed(EmbedHook hook) {
        this.embedHook = hook;
    }

    /** A complete reply ({@code finishReason = stop}) with the given text. */
    public void answerWith(BiFunction<String, String, String> answer) {
        this.chatReply = (system, user) -> new ChatReply(answer.apply(system, user), Optional.of("stop"));
    }

    /** Full control over the reply, finish reason included, or a thrown failure. */
    public void replyWith(BiFunction<String, String, ChatReply> reply) {
        this.chatReply = reply;
    }

    /** Replaces the question-embedding function (for example to throw, or to return a fixed vector). */
    public void embedQueryWith(Function<String, float[]> embedding) {
        this.queryEmbedding = embedding;
    }

    /** Makes every model call ({@code embed}, {@code embedQuery}, {@code chat}) throw this failure. */
    public void failEveryCallWith(Supplier<? extends RuntimeException> failure) {
        this.failure = failure;
    }

    public void dimension(int dimension) {
        this.dimension = dimension;
    }

    public void reset() {
        embedCalls.set(0);
        embedQueryCalls.set(0);
        chatCalls.set(0);
        embedProfiles.clear();
        embedInputs.clear();
        dimension = DIMENSION;
        queryEmbedding = text -> vector(text, dimension);
        chatReply = (system, user) -> new ChatReply(DEFAULT_REPLY, Optional.of("stop"));
        failure = null;
        reachable = null;
        embedHook = (call, texts) -> {};
    }

    private void throwIfFailing() {
        Supplier<? extends RuntimeException> current = failure;
        if (current != null) {
            throw current.get();
        }
    }

    /** Normalised bag-of-words vector: each lower-case word adds 1 to bucket hash(word) mod size. */
    public static float[] vector(String text, int size) {
        float[] vector = new float[size];
        for (String word : text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            if (word.length() > 2) {
                vector[Math.floorMod(word.hashCode(), size)] += 1f;
            }
        }
        double norm = 0;
        for (float v : vector) {
            norm += v * v;
        }
        if (norm == 0) {
            vector[0] = 1f;
            return vector;
        }
        float scale = (float) (1.0 / Math.sqrt(norm));
        for (int i = 0; i < size; i++) {
            vector[i] *= scale;
        }
        return vector;
    }
}
