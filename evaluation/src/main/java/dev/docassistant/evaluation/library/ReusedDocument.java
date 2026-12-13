package dev.docassistant.evaluation.library;

/** A sample the library already held (the service answered 409 DUPLICATE_DOCUMENT). Never deleted by the run. */
public record ReusedDocument(String sampleFileName, String documentId) implements LibraryEntry {}
