package dev.docassistant.answering;

import dev.docassistant.index.RetrievedChunk;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Builds citations from the valid labels {@link ReplyInterpreter} read from a reply (BR8.6; u1 BR4.3, BR4.5).
 *
 * <ul>
 *   <li>One citation per distinct label, in the order given (first reference).
 *   <li>A label outside {@code 1..n} for {@code n} supplied chunks is ignored, as defence in depth: the
 *       interpreter already drops it.
 *   <li>Each citation uses the chunk's own stored metadata and the first {@code excerptLength} characters of
 *       its text, so a manipulated answer cannot invent a source.
 * </ul>
 */
public final class CitationAssembler {

    private final int excerptLength;

    public CitationAssembler(int excerptLength) {
        if (excerptLength < 1) {
            throw new IllegalArgumentException("excerptLength must be >= 1");
        }
        this.excerptLength = excerptLength;
    }

    public List<Citation> assemble(List<Integer> validLabels, List<RetrievedChunk> chunks) {
        Set<Integer> labels = new LinkedHashSet<>();
        for (Integer label : validLabels) {
            if (label != null && label >= 1 && label <= chunks.size()) {
                labels.add(label);
            }
        }
        List<Citation> citations = new ArrayList<>(labels.size());
        for (int label : labels) {
            RetrievedChunk chunk = chunks.get(label - 1);
            citations.add(new Citation(chunk.documentId(), chunk.fileName(), chunk.page(), excerpt(chunk.text())));
        }
        return citations;
    }

    private String excerpt(String text) {
        String stripped = text.strip();
        return stripped.length() <= excerptLength ? stripped : stripped.substring(0, excerptLength);
    }
}
