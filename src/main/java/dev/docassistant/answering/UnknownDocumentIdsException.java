package dev.docassistant.answering;

import dev.docassistant.operations.CatalogueException;
import dev.docassistant.operations.ErrorCode;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Some {@code documentIds} name no document (BR7.1; contract C2 {@code UNKNOWN_DOCUMENT_IDS}, 400). The response
 * carries the unknown IDs, which the caller sent, as {@code unknownDocumentIds}; the log message carries only
 * their count.
 */
class UnknownDocumentIdsException extends CatalogueException {

    private final List<UUID> unknownIds;

    UnknownDocumentIdsException(List<UUID> unknownIds) {
        super(
                ErrorCode.UNKNOWN_DOCUMENT_IDS,
                "Unknown document IDs: count=" + unknownIds.size(),
                null,
                null,
                Map.of("unknownDocumentIds", List.copyOf(unknownIds)));
        this.unknownIds = List.copyOf(unknownIds);
    }

    List<UUID> unknownIds() {
        return unknownIds;
    }
}
