package dev.docassistant.ingestion;

/**
 * The extracted text of one physical page (BR2.1). {@code pageNumber} is 1-based and follows the
 * physical page order, never the printed page label.
 */
public record PageText(int pageNumber, String text) {

    public PageText {
        if (pageNumber < 1) {
            throw new IllegalArgumentException("pageNumber must be >= 1");
        }
        if (text == null) {
            throw new IllegalArgumentException("text must not be null");
        }
    }

    /** Never prints the page text (NFR8.1). */
    @Override
    public String toString() {
        return "PageText[pageNumber=" + pageNumber + ", length=" + text.length() + "]";
    }
}
