package dev.docassistant.documents;

import dev.docassistant.operations.CatalogueException;
import dev.docassistant.operations.ErrorCode;

/**
 * An accepted upload could not be written to its temporary file (BR13.1; {@code 500 INTERNAL_ERROR}). The
 * message is constant: the cause's message can quote a path and is never rendered or logged.
 */
public class UploadStorageException extends CatalogueException {

    public UploadStorageException(Throwable cause) {
        super(ErrorCode.INTERNAL_ERROR, "The upload could not be stored", cause);
    }
}
