package dev.docassistant.documents;

import java.util.UUID;

/** A document has no queued file (deleted, or swept). The message carries the document ID only. */
public class UploadMissingException extends RuntimeException {

    public UploadMissingException(UUID documentId) {
        super("No queued upload for document " + documentId);
    }
}
