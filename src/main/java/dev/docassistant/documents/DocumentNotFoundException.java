package dev.docassistant.documents;

import dev.docassistant.operations.CatalogueException;
import dev.docassistant.operations.ErrorCode;
import java.util.UUID;

/** No document has the requested identifier (BR1.5; contract C2: {@code DOCUMENT_NOT_FOUND}, 404). */
public class DocumentNotFoundException extends CatalogueException {

    public DocumentNotFoundException(UUID id) {
        super(ErrorCode.DOCUMENT_NOT_FOUND, "Document " + id + " not found", null);
    }
}
