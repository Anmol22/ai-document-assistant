package dev.docassistant.evaluation.client;

import java.util.Set;
import java.util.TreeSet;

/**
 * The documents every question of the run is limited to (BR21.5). The client's ask operation requires one, so a
 * question can never be sent without a scope, and it takes no other document list.
 */
public record QuestionScope(Set<String> documentIds) {

    public QuestionScope {
        if (documentIds == null || documentIds.isEmpty()) {
            throw new IllegalArgumentException("a question scope needs at least one document id");
        }
        documentIds = java.util.Collections.unmodifiableSet(new TreeSet<>(documentIds));
    }
}
