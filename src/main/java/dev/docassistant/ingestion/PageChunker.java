package dev.docassistant.ingestion;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Splits each page's text into chunks on its own (BR2.2-BR2.4).
 *
 * <ul>
 *   <li>A page of at most {@code chunkSize} characters (after trimming) is one chunk.
 *   <li>Otherwise the cut lands on the last paragraph break at or before {@code chunkSize}, else the
 *       last sentence end, else a hard cut at {@code chunkSize}.
 *   <li>The next chunk starts {@code chunkOverlap} characters before the cut (moved forward to the
 *       next word start), never before the page start and never on another page.
 *   <li>Empty or whitespace-only chunks are dropped.
 * </ul>
 *
 * Candidate boundaries are only accepted beyond {@code start + chunkOverlap}, so the next start is
 * always after the previous start and chunking can never stall. Chunks never exceed {@code
 * chunkSize} characters.
 */
public final class PageChunker {

    private static final Pattern PARAGRAPH_BREAK = Pattern.compile("\\n[ \\t\\x0B\\f\\r]*\\n");
    private static final Pattern SENTENCE_END = Pattern.compile("[.!?](?=\\s)");

    private final int chunkSize;
    private final int chunkOverlap;

    public PageChunker(int chunkSize, int chunkOverlap) {
        if (chunkSize < 1) {
            throw new IllegalArgumentException("chunkSize must be >= 1");
        }
        if (chunkOverlap < 0 || chunkOverlap >= chunkSize) {
            throw new IllegalArgumentException("chunkOverlap must be >= 0 and smaller than chunkSize");
        }
        this.chunkSize = chunkSize;
        this.chunkOverlap = chunkOverlap;
    }

    /**
     * The chunks of a document plus how many empty or whitespace-only candidates were dropped (BR2.4:
     * dropped silently, counted in the ingestion log by document id).
     */
    public record Chunking(List<ChunkDraft> chunks, int droppedEmpty) {

        public Chunking {
            chunks = List.copyOf(chunks);
        }
    }

    /** Chunks every page independently, in page order. */
    public List<ChunkDraft> chunk(List<PageText> pages) {
        return chunkCounting(pages).chunks();
    }

    /** As {@link #chunk(List)}, also counting the dropped empty candidates. */
    public Chunking chunkCounting(List<PageText> pages) {
        List<ChunkDraft> chunks = new ArrayList<>();
        int[] dropped = {0};
        for (PageText page : pages) {
            chunks.addAll(chunkPage(page, dropped));
        }
        return new Chunking(chunks, dropped[0]);
    }

    private List<ChunkDraft> chunkPage(PageText page, int[] dropped) {
        String text = page.text();
        List<ChunkDraft> chunks = new ArrayList<>();
        String whole = text.strip();
        if (whole.isEmpty()) {
            dropped[0]++;
            return chunks;
        }
        if (whole.length() <= chunkSize) {
            chunks.add(new ChunkDraft(page.pageNumber(), 0, whole));
            return chunks;
        }

        int length = text.length();
        int start = 0;
        int index = 0;
        while (start < length) {
            start = skipWhitespace(text, start);
            if (start >= length) {
                break;
            }
            int end = length - start <= chunkSize ? length : cutPosition(text, start);
            String piece = text.substring(start, end).strip();
            if (piece.isEmpty()) {
                dropped[0]++;
            } else {
                chunks.add(new ChunkDraft(page.pageNumber(), index++, piece));
            }
            if (end >= length) {
                break;
            }
            start = nextStart(text, start, end);
        }
        return chunks;
    }

    private int cutPosition(String text, int start) {
        int limit = start + chunkSize;
        int minimum = start + chunkOverlap;

        int paragraph = lastMatchStart(PARAGRAPH_BREAK.matcher(text), start, minimum, limit);
        if (paragraph > 0) {
            return paragraph;
        }
        int sentence = lastMatchStart(SENTENCE_END.matcher(text), start, minimum, limit - 1);
        if (sentence > 0) {
            return sentence + 1; // keep the punctuation mark in this chunk
        }
        return limit;
    }

    /** The start of the last match whose start lies in {@code (minimum, maximum]}, or -1. */
    private static int lastMatchStart(Matcher matcher, int from, int minimum, int maximum) {
        int found = -1;
        if (!matcher.find(from)) {
            return found;
        }
        do {
            if (matcher.start() > maximum) {
                break;
            }
            if (matcher.start() > minimum) {
                found = matcher.start();
            }
        } while (matcher.find());
        return found;
    }

    private int nextStart(String text, int start, int end) {
        int next = Math.max(end - chunkOverlap, start + 1);
        // Move forward to the start of a word so the overlap does not begin mid-word.
        if (next > 0 && !Character.isWhitespace(text.charAt(next - 1))) {
            for (int i = next; i < end; i++) {
                if (Character.isWhitespace(text.charAt(i))) {
                    return i + 1;
                }
            }
        }
        return next;
    }

    private static int skipWhitespace(String text, int position) {
        int p = position;
        while (p < text.length() && Character.isWhitespace(text.charAt(p))) {
            p++;
        }
        return p;
    }
}
