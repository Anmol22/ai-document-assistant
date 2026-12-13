package dev.docassistant.evaluation.library;

import java.util.List;

/** What happened to the library at the end of the run (BR21.6). */
public record CleanupSummary(int deleted, int reusedLeft, List<String> notDeleted) {

    public CleanupSummary {
        notDeleted = List.copyOf(notDeleted);
    }

    /** True when the run touched the library at all. */
    public boolean any() {
        return deleted > 0 || reusedLeft > 0 || !notDeleted.isEmpty();
    }
}
