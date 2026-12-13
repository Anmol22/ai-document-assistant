package dev.docassistant.evaluation.library;

/** A sample this run uploaded (the service answered 202). Only this type may be deleted by the run. */
public record UploadedDocument(String sampleFileName, String documentId) implements LibraryEntry {}
