package dev.docassistant.documents;

import dev.docassistant.operations.CatalogueException;
import dev.docassistant.operations.ErrorCode;
import dev.docassistant.operations.ProblemHandler;
import java.util.Map;
import org.springframework.util.unit.DataSize;

/**
 * An upload failed a check before anything was stored (BR11.1-BR11.3): {@code MISSING_FILE}, {@code
 * EMPTY_UPLOAD}, {@code FILE_TOO_LARGE} (the detail names the limit) or {@code UNSUPPORTED_MEDIA_TYPE}. The
 * message and detail never carry the file name or content.
 */
public class UploadRejectedException extends CatalogueException {

    private UploadRejectedException(ErrorCode code, String detail) {
        super(code, "Upload rejected: " + code.name(), null, detail, Map.of());
    }

    static UploadRejectedException of(ErrorCode code) {
        return new UploadRejectedException(code, null);
    }

    static UploadRejectedException tooLarge(DataSize limit) {
        return new UploadRejectedException(ErrorCode.FILE_TOO_LARGE, ProblemHandler.fileTooLargeDetail(limit));
    }
}
