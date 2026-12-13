package dev.docassistant.evaluation.library;

/**
 * What the run knows about one sample after putting it in the library (entities.md, LibraryEntry). The two origins are
 * separate types so that a reused document cannot be passed where only an uploaded one may go (NFR7.21).
 */
public sealed interface LibraryEntry permits UploadedDocument, ReusedDocument {

    String sampleFileName();

    String documentId();
}
