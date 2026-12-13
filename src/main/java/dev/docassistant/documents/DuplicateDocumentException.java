package dev.docassistant.documents;

import dev.docassistant.operations.CatalogueException;
import dev.docassistant.operations.ErrorCode;
import java.util.Map;
import java.util.UUID;

/**
 * The upload has the same content as an active document (BR12.1, BR12.3; {@code 409 DUPLICATE_DOCUMENT}). The
 * response names the existing document's ID, never its file name.
 */
public class DuplicateDocumentException extends CatalogueException {

    private final UUID existingDocumentId;

    public DuplicateDocumentException(UUID existingDocumentId) {
        super(
                ErrorCode.DUPLICATE_DOCUMENT,
                "Duplicate of document " + existingDocumentId,
                null,
                null,
                Map.of("existingDocumentId", existingDocumentId));
        this.existingDocumentId = existingDocumentId;
    }

    public UUID existingDocumentId() {
        return existingDocumentId;
    }
}
