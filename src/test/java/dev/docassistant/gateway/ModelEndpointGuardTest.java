package dev.docassistant.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class ModelEndpointGuardTest {

    private static final List<String> DEFAULT_HOSTS = List.of("localhost", "127.0.0.1", "host.docker.internal");

    static ModelGatewayProperties properties(String chatUrl, String embeddingUrl, List<String> hosts) {
        return new ModelGatewayProperties(
                chatUrl,
                embeddingUrl,
                "qwen2.5-7b-instruct",
                "nomic-embed-text-v1.5",
                768,
                hosts,
                Duration.ofSeconds(5),
                Duration.ofSeconds(30),
                Duration.ofSeconds(60),
                2,
                Duration.ofMillis(200),
                Duration.ofMillis(400),
                32,
                Duration.ofSeconds(10),
                Duration.ofSeconds(20));
    }

    @Test
    void acceptsAllowListedLocalHosts() {
        ModelEndpointGuard.Endpoints endpoints = ModelEndpointGuard.check(
                properties("http://host.docker.internal:1234/v1", "http://LOCALHOST:1234/v1", DEFAULT_HOSTS));

        assertThat(endpoints.chat().getHost()).isEqualTo("host.docker.internal");
        assertThat(endpoints.embedding().getPort()).isEqualTo(1234);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void missingChatUrlFailsAndNamesTheSetting(String chatUrl) {
        assertThatThrownBy(
                        () -> ModelEndpointGuard.check(properties(chatUrl, "http://localhost:1234/v1", DEFAULT_HOSTS)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("gateway.chat-base-url")
                .hasMessageContaining("no default");
    }

    @Test
    void missingEmbeddingUrlFailsAndNamesTheSetting() {
        assertThatThrownBy(() -> ModelEndpointGuard.check(properties("http://localhost:1234/v1", null, DEFAULT_HOSTS)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("gateway.embedding-base-url");
    }

    @Test
    void cloudHostIsRejectedAndNamed() {
        assertThatThrownBy(() -> ModelEndpointGuard.check(
                        properties("https://api.openai.com/v1", "http://localhost:1234/v1", DEFAULT_HOSTS)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("api.openai.com")
                .hasMessageContaining("gateway.chat-base-url");
    }

    @Test
    void lookalikeHostIsRejectedBecauseMatchingIsExact() {
        assertThatThrownBy(() -> ModelEndpointGuard.check(
                        properties("http://localhost:1234/v1", "http://localhost.evil.example/v1", DEFAULT_HOSTS)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("localhost.evil.example");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"not a url", "ftp://localhost/v1", "localhost:1234", "http:///v1", "http://user:pw@localhost/v1"
            })
    void unparseableOrNonHttpUrlIsRejected(String url) {
        assertThatThrownBy(() -> ModelEndpointGuard.check(properties(url, "http://localhost:1234/v1", DEFAULT_HOSTS)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("gateway.chat-base-url");
    }

    @Test
    void allowListCanBeExtendedByConfiguration() {
        ModelEndpointGuard.Endpoints endpoints = ModelEndpointGuard.check(properties(
                "http://gpu-box.lan:1234/v1", "http://gpu-box.lan:1234/v1", List.of("localhost", "gpu-box.lan")));

        assertThat(endpoints.chat().getHost()).isEqualTo("gpu-box.lan");
    }

    @Test
    void emptyAllowListFailsStartup() {
        assertThatThrownBy(() -> ModelEndpointGuard.check(
                        properties("http://localhost:1234/v1", "http://localhost:1234/v1", List.of(" "))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("gateway.allowed-hosts");
    }

    @Test
    void missingModelNameFailsAndNamesTheSetting() {
        ModelGatewayProperties noChatModel = new ModelGatewayProperties(
                "http://localhost:1234/v1",
                "http://localhost:1234/v1",
                " ",
                "nomic-embed-text-v1.5",
                768,
                DEFAULT_HOSTS,
                Duration.ofSeconds(5),
                Duration.ofSeconds(30),
                Duration.ofSeconds(60),
                2,
                Duration.ofMillis(200),
                Duration.ofMillis(400),
                32,
                Duration.ofSeconds(10),
                Duration.ofSeconds(20));

        assertThatThrownBy(() -> ModelEndpointGuard.check(noChatModel))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("gateway.chat-model");
    }
}
