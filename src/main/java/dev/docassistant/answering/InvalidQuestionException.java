package dev.docassistant.answering;

import dev.docassistant.operations.CatalogueException;
import dev.docassistant.operations.ErrorCode;
import java.util.Map;

/**
 * The question request breaks a validation rule (BR6.1-BR6.3; contract C2 {@code INVALID_QUESTION}, 400). The
 * detail names the field and the limit only, never the question text (BR6.5).
 */
class InvalidQuestionException extends CatalogueException {

    private final String field;

    InvalidQuestionException(String field, String detail) {
        super(ErrorCode.INVALID_QUESTION, "Invalid question request: " + field, null, detail, Map.of());
        this.field = field;
    }

    String field() {
        return field;
    }
}
