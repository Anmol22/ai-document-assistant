package dev.docassistant.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.util.UrlPathHelper;

class ExemptionPolicyTest {

    private final ExemptionPolicy policy = ExemptionPolicy.standard();

    @Test
    void theListIsExactlyTheFiveEntriesOfTheDesign() {
        assertThat(ExemptionPolicy.EXACT_PATHS)
                .containsExactlyInAnyOrder(
                        "/actuator/health", "/v3/api-docs", "/v3/api-docs/swagger-config", "/swagger-ui.html");
        assertThat(ExemptionPolicy.PREFIX).isEqualTo("/swagger-ui/");
        assertThat(ExemptionPolicy.EXACT_PATHS).hasSize(4);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/actuator/health",
                "/v3/api-docs",
                "/v3/api-docs/swagger-config",
                "/swagger-ui.html",
                "/swagger-ui/index.html",
                "/swagger-ui/swagger-ui-bundle.js",
                "/swagger-ui/swagger-initializer.js"
            })
    void everyEntryIsExemptForGetAndHead(String path) {
        assertThat(exempt("GET", path)).as("GET " + path).isTrue();
        assertThat(exempt("HEAD", path)).as("HEAD " + path).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/actuator/health",
                "/v3/api-docs",
                "/v3/api-docs/swagger-config",
                "/swagger-ui.html",
                "/swagger-ui/index.html"
            })
    void everyOtherMethodNeedsTheKeyOnEveryEntry(String path) {
        for (String method : List.of("POST", "PUT", "DELETE", "PATCH", "OPTIONS", "TRACE", "get", "Get", "")) {
            assertThat(exempt(method, path)).as(method + " " + path).isFalse();
        }
        assertThat(policy.isExempt(null, path, path)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/actuator/health/",
                "//actuator/health",
                "/actuator//health",
                "/actuator\\health",
                "/actuator/health;x=1",
                "/actuator/health;jsessionid=1",
                "/actuator/%68ealth",
                "/actuator%2Fhealth",
                "/Actuator/Health",
                "/ACTUATOR/HEALTH",
                "/actuator/health/db",
                "/actuator/health/liveness",
                "/actuator",
                "/actuator/env",
                "/actuator/info",
                "/actuator/../actuator/health",
                "/actuator/./health",
                "/swagger-ui/%2e%2e/api/v1/documents",
                "/swagger-ui/../api/v1/documents",
                "/swagger-ui/..",
                "/swagger-ui",
                "/swagger-ui.html/",
                "/swagger-ui.htm",
                "//swagger-ui/index.html",
                "/Swagger-UI/index.html",
                "/v3/api-docs/",
                "/v3/api-docs/other",
                "/v3/api-docs.yaml",
                "/v3/api-docs/swagger-config/",
                "/api/v1/documents",
                "/",
                ""
            })
    void everyOtherSpellingOrPathNeedsTheKey(String path) {
        assertThat(exempt("GET", path)).as(path).isFalse();
        assertThat(exempt("HEAD", path)).as(path).isFalse();
    }

    @Test
    void aMethodOverrideHeaderOnAPostIsIgnoredBecauseTheRealMethodDecides() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/actuator/health");
        request.addHeader("X-HTTP-Method-Override", "GET");
        request.addHeader("X-Method-Override", "GET");

        assertThat(policy.isExempt(
                        request.getMethod(),
                        request.getRequestURI(),
                        UrlPathHelper.defaultInstance.getPathWithinApplication(request)))
                .isFalse();
    }

    @Test
    void aMissingNormalizedPathIsNotExempt() {
        assertThat(policy.isExempt("GET", "/actuator/health", null)).isFalse();
    }

    @Test
    void plainUriDetectionRejectsEveryAmbiguousSpelling() {
        assertThat(ExemptionPolicy.isPlain("/api/v1/documents")).isTrue();
        assertThat(ExemptionPolicy.isPlain("/api/v1/documents/")).isTrue();
        assertThat(ExemptionPolicy.isPlain(null)).isFalse();
        assertThat(ExemptionPolicy.isPlain("api/v1")).isFalse();
        assertThat(ExemptionPolicy.isPlain("/api;x=1/v1")).isFalse();
        assertThat(ExemptionPolicy.isPlain("/api%2Fv1")).isFalse();
        assertThat(ExemptionPolicy.isPlain("/api\\v1")).isFalse();
        assertThat(ExemptionPolicy.isPlain("//api/v1")).isFalse();
        assertThat(ExemptionPolicy.isPlain("/api/../v1")).isFalse();
        assertThat(ExemptionPolicy.isPlain("/api/./v1")).isFalse();
        assertThat(ExemptionPolicy.isPlain("/api/..")).isFalse();
    }

    @Test
    void aCustomPolicyWithoutAPrefixHasNoPrefixEntry() {
        ExemptionPolicy custom = ExemptionPolicy.of(Set.of("/only"), null);

        assertThat(custom.isExempt("GET", "/only", "/only")).isTrue();
        assertThat(custom.isExempt("GET", "/swagger-ui/index.html", "/swagger-ui/index.html"))
                .isFalse();
    }

    private boolean exempt(String method, String rawUri) {
        MockHttpServletRequest request = new MockHttpServletRequest(method.isEmpty() ? "GET" : method, rawUri);
        String path = UrlPathHelper.defaultInstance.getPathWithinApplication(request);
        return policy.isExempt(method, request.getRequestURI(), path);
    }
}
