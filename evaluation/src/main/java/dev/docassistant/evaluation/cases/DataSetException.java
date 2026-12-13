package dev.docassistant.evaluation.cases;

/**
 * The committed data set (case file or samples) is wrong. The message names the case id and the broken condition,
 * never the question text or the document text (BR20.1, BR20.3).
 */
public final class DataSetException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public DataSetException(String message) {
        super(message);
    }
}
