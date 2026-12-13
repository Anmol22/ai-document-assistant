package dev.docassistant.gateway;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;

/**
 * Startup validation of the model endpoints (BR5.1, BR5.2, NFR2.1, NFR2.2). It runs before any
 * client is built and fails startup when a base URL is blank, cannot be parsed, is not http(s), or
 * points at a host outside the allow-list. Model names must be set too. The error names the setting
 * or the host, never a default address: there is none.
 */
public final class ModelEndpointGuard {

    static final String CHAT_BASE_URL = "gateway.chat-base-url (CHAT_BASE_URL)";
    static final String EMBEDDING_BASE_URL = "gateway.embedding-base-url (EMBEDDING_BASE_URL)";
    static final String CHAT_MODEL = "gateway.chat-model (CHAT_MODEL)";
    static final String EMBEDDING_MODEL = "gateway.embedding-model (EMBEDDING_MODEL)";

    private ModelEndpointGuard() {}

    /** Validated chat and embedding base URLs. */
    public record Endpoints(URI chat, URI embedding) {}

    public static Endpoints check(ModelGatewayProperties properties) {
        List<String> allowed = properties.allowedHosts().stream()
                .map(host -> host.strip().toLowerCase(Locale.ROOT))
                .filter(host -> !host.isEmpty())
                .toList();
        if (allowed.isEmpty()) {
            throw new IllegalStateException("gateway.allowed-hosts (ALLOWED_MODEL_HOSTS) must list at least one host");
        }
        URI chat = validUrl(CHAT_BASE_URL, properties.chatBaseUrl(), allowed);
        URI embedding = validUrl(EMBEDDING_BASE_URL, properties.embeddingBaseUrl(), allowed);
        required(CHAT_MODEL, properties.chatModel());
        required(EMBEDDING_MODEL, properties.embeddingModel());
        return new Endpoints(chat, embedding);
    }

    private static URI validUrl(String setting, String value, List<String> allowedHosts) {
        required(setting, value);
        URI uri;
        try {
            uri = new URI(value.strip());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(setting + " is not a valid URL", e);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new IllegalStateException(setting + " must be an http or https URL");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new IllegalStateException(setting + " has no host");
        }
        if (uri.getUserInfo() != null) {
            throw new IllegalStateException(setting + " must not contain credentials");
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        if (!allowedHosts.contains(host)) {
            throw new IllegalStateException(setting + " points at host '" + uri.getHost()
                    + "', which is not in gateway.allowed-hosts " + allowedHosts
                    + ". Only a local LM Studio host is allowed.");
        }
        return uri;
    }

    private static void required(String setting, String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(setting + " must be set explicitly; there is no default");
        }
    }
}
