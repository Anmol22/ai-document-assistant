package dev.docassistant.gateway;

import dev.docassistant.operations.CatalogueException;
import dev.docassistant.operations.ErrorCode;

/**
 * The chat model is healthy but busy: a question waited the configured {@code chatQueueWait} for the single
 * chat permit without getting it, or was interrupted while waiting (contract C2: {@code LLM_BUSY}, 429; u2
 * reliability-design section 2). No chat call was made. A separate type from {@link
 * ModelUnavailableException}, so the two map to different codes.
 */
public class ModelBusyException extends CatalogueException {

    public ModelBusyException(String message) {
        super(ErrorCode.LLM_BUSY, message, null);
    }
}
