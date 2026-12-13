package dev.docassistant.evaluation.client;

/**
 * Holds the API key. Its text form is a fixed mask, so a string concatenation, a log call or an exception message that
 * includes the object never prints the key (NFR7.19). The real value is read in one place only: the client that sets
 * the {@code X-API-Key} header.
 */
public final class ApiKey {

    private final String value;

    public ApiKey(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("API_KEY is not set");
        }
        this.value = value;
    }

    /** Package-private on purpose: only {@link ServiceClient} may read the key. */
    String value() {
        return value;
    }

    @Override
    public String toString() {
        return "ApiKey[****]";
    }
}
