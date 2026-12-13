package dev.docassistant.gateway;

import java.util.Objects;
import java.util.Optional;

/**
 * One chat completion: the reply text and, when the server sent one, its finish reason (for example {@code
 * stop} or {@code length}; u2 reliability-design section 3).
 */
public record ChatReply(String text, Optional<String> finishReason) {

    public ChatReply {
        Objects.requireNonNull(text, "text");
        finishReason = finishReason == null ? Optional.empty() : finishReason.filter(reason -> !reason.isBlank());
    }

    /** Never prints the reply text (NFR8.1). */
    @Override
    public String toString() {
        return "ChatReply[length=" + text.length() + ", finishReason=" + finishReason.orElse("-") + "]";
    }
}
