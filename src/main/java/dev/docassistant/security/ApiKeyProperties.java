package dev.docassistant.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The shared API key (BR5.3, NFR7.1). It comes only from the environment ({@code API_KEY}); a missing
 * or blank key fails startup. The value is never logged or printed.
 */
@ConfigurationProperties("security")
public record ApiKeyProperties(String apiKey) {

    public ApiKeyProperties {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("security.api-key (API_KEY) must be set; there is no default");
        }
    }

    /** Never prints the key. */
    @Override
    public String toString() {
        return "ApiKeyProperties[apiKey=****]";
    }
}
