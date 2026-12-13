package dev.docassistant.ingestion;

/** Extraction stopped because the document is no longer wanted (deleted while processing, BR15.4). */
public final class ExtractionCancelledException extends RuntimeException {

    public ExtractionCancelledException() {
        super("PDF extraction cancelled");
    }
}
