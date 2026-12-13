package dev.docassistant.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.core.Ordered;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

@ExtendWith(OutputCaptureExtension.class)
class ApiKeyFilterTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final ApiKeyFilter filter = new ApiKeyFilter(new ApiKeyProperties("correct-key"));

    @Test
    void correctKeyPassesThrough() throws Exception {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = run(request("/api/v1/documents", "correct-key"), chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    void missingKeyIsUnauthorizedWithTheStandardProblemBody() throws Exception {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletRequest request = request("/api/v1/questions", null);
        request.setAttribute("requestId", "req-401");

        MockHttpServletResponse response = run(request, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentType()).startsWith("application/problem+json");
        JsonNode body = JSON.readTree(response.getContentAsString());
        assertThat(body.get("code").asText()).isEqualTo("UNAUTHORIZED");
        assertThat(body.get("status").asInt()).isEqualTo(401);
        assertThat(body.get("title").asText()).isEqualTo("Unauthorized");
        assertThat(body.get("type").asText()).isEqualTo("urn:docassistant:problem:unauthorized");
        assertThat(body.get("requestId").asText()).isEqualTo("req-401");
        assertThat(body.get("instance").asText()).isEqualTo("/api/v1/questions");
        assertThat(response.getHeader("X-Request-Id")).isEqualTo("req-401");
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void theUnauthorizedAnswerIsTheSameBytesForEveryKindOfFailureAndHasNoChallenge() throws Exception {
        List<String> bodies = new ArrayList<>();
        for (String presented :
                new String[] {null, "", "x", "correct-ke", "correct-key-but-much-longer", "wrong-key"}) {
            MockHttpServletRequest request = request("/api/v1/documents", presented);
            request.setAttribute("requestId", "same-id");
            MockFilterChain chain = new MockFilterChain();

            MockHttpServletResponse response = run(request, chain);

            assertThat(response.getStatus()).as("key=" + presented).isEqualTo(401);
            assertThat(response.getHeader("WWW-Authenticate")).isNull();
            assertThat(response.getHeaderNames()).containsExactlyInAnyOrder("X-Request-Id", "Content-Type");
            assertThat(chain.getRequest()).isNull();
            bodies.add(response.getContentAsString());
        }

        assertThat(bodies).hasSize(6).allSatisfy(body -> assertThat(body).isEqualTo(bodies.get(0)));
    }

    @Test
    void anUnknownPathWithoutAKeyGetsTheSameUnauthorizedAnswerAsAKnownOne() throws Exception {
        MockHttpServletRequest known = request("/api/v1/documents", null);
        MockHttpServletRequest unknown = request("/api/v1/nothing/here", null);
        known.setAttribute("requestId", "id");
        unknown.setAttribute("requestId", "id");

        JsonNode knownBody = JSON.readTree(run(known, new MockFilterChain()).getContentAsString());
        MockHttpServletResponse unknownResponse = run(unknown, new MockFilterChain());
        JsonNode unknownBody = JSON.readTree(unknownResponse.getContentAsString());

        assertThat(unknownResponse.getStatus()).isEqualTo(401);
        assertThat(unknownBody.get("code").asText()).isEqualTo("UNAUTHORIZED");
        // Only the caller's own path differs; nothing says whether the path exists.
        ((com.fasterxml.jackson.databind.node.ObjectNode) knownBody).remove("instance");
        ((com.fasterxml.jackson.databind.node.ObjectNode) unknownBody).remove("instance");
        assertThat(unknownBody).isEqualTo(knownBody);
    }

    @Test
    void wrongKeyIsUnauthorized() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        assertThat(run(request("/api/v1/documents", "wrong-key"), chain).getStatus())
                .isEqualTo(401);
        assertThat(run(request("/api/v1/documents", "correct-key-but-longer"), new MockFilterChain())
                        .getStatus())
                .isEqualTo(401);
        assertThat(run(request("/api/v1/documents", ""), new MockFilterChain()).getStatus())
                .isEqualTo(401);
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void theComparisonUsesTheConstantTimeMessageDigestCall() {
        var filterClass =
                new ClassFileImporter().importClasses(ApiKeyFilter.class).get(ApiKeyFilter.class);

        assertThat(filterClass.getMethodCallsFromSelf())
                .anyMatch(call -> call.getTargetOwner().isEquivalentTo(MessageDigest.class)
                        && call.getName().equals("isEqual"))
                .noneMatch(call -> call.getTargetOwner().isEquivalentTo(String.class)
                        && call.getName().equals("equals"));
    }

    @Test
    void theLogLineHasTheMethodAndWhetherAKeyWasPresentAndNeverTheKeyOrThePath(CapturedOutput output) throws Exception {
        MockHttpServletRequest request = request("/api/v1/documents/SECRET-PATH-SEGMENT", "presented-SECRET-KEY");
        request.setQueryString("q=SECRET-QUERY");

        run(request, new MockFilterChain());
        run(request("/api/v1/documents", null), new MockFilterChain());

        String logs = output.getAll();
        assertThat(logs)
                .contains("request.unauthorized method=GET keyPresent=true")
                .contains("request.unauthorized method=GET keyPresent=false")
                .doesNotContain("presented-SECRET-KEY")
                .doesNotContain("correct-key")
                .doesNotContain("SECRET-PATH-SEGMENT")
                .doesNotContain("SECRET-QUERY");
    }

    @Test
    void aNonStandardMethodIsNeverLoggedByName(CapturedOutput output) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("EVIL-METHOD", "/api/v1/documents");

        MockHttpServletResponse response = run(request, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(output.getAll()).contains("method=other").doesNotContain("EVIL-METHOD");
    }

    @Test
    void pathsOutsideApiAreProtectedToo() throws Exception {
        for (String path : List.of("/apidocs", "/", "/error", "/anything/else")) {
            MockFilterChain chain = new MockFilterChain();
            assertThat(run(request(path, null), chain).getStatus()).as(path).isEqualTo(401);
            assertThat(chain.getRequest()).as(path).isNull();
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/api;x=1/v1/documents",
                "/api;x=1/v1/documents/00000000-0000-0000-0000-000000000000",
                "/api/v1;x=1/documents",
                "//api/v1/documents",
                "/api//v1/documents",
                "/API/v1/documents",
                "/Api/V1/Documents",
                "/api/v1/../v1/documents",
                "/api/./v1/documents",
                "/api%2Fv1%2Fdocuments",
                "/api%2fv1/documents",
                "/%61pi/v1/documents",
                "/api/v1/documents/",
                "/api\\v1\\documents"
            })
    void unusualSpellingsOfApiPathsNeedTheKey(String path) throws Exception {
        MockFilterChain chain = new MockFilterChain();

        assertThat(run(request(path, null), chain).getStatus()).isEqualTo(401);
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void anExemptPathPassesOnlyWhenSpelledPlainly() throws Exception {
        ApiKeyFilter withExemption =
                new ApiKeyFilter(new ApiKeyProperties("correct-key"), ExemptionPolicy.of(Set.of("/api/v1/open"), null));

        MockFilterChain plain = new MockFilterChain();
        withExemption.doFilter(request("/api/v1/open", null), new MockHttpServletResponse(), plain);
        assertThat(plain.getRequest()).isNotNull();

        for (String disguised : List.of(
                "/api;x=1/v1/open",
                "/api/v1/open;jsessionid=1",
                "//api/v1/open",
                "/API/v1/open",
                "/api/v1/../v1/open",
                "/api/./v1/open",
                "/api%2Fv1%2Fopen",
                "/api/v1/op%65n",
                "/api/v1/open/",
                "/api/v1/open/../../v1/documents",
                "/api/v1/documents")) {
            MockFilterChain chain = new MockFilterChain();
            MockHttpServletResponse response = new MockHttpServletResponse();
            withExemption.doFilter(request(disguised, null), response, chain);
            assertThat(response.getStatus()).as(disguised).isEqualTo(401);
            assertThat(chain.getRequest()).as(disguised).isNull();
        }
    }

    @Test
    void theStandardExemptionsPassWithoutAKeyOnlyForReadingAndOnlyWhenPlain() throws Exception {
        for (String path : List.of("/actuator/health", "/v3/api-docs", "/swagger-ui.html", "/swagger-ui/index.html")) {
            MockFilterChain chain = new MockFilterChain();
            assertThat(run(request(path, null), chain).getStatus()).as(path).isEqualTo(200);
            assertThat(chain.getRequest()).as(path).isNotNull();
        }
        MockFilterChain post = new MockFilterChain();
        MockHttpServletRequest postRequest = new MockHttpServletRequest("POST", "/actuator/health");
        MockHttpServletResponse postResponse = new MockHttpServletResponse();
        filter.doFilter(postRequest, postResponse, post);
        assertThat(postResponse.getStatus()).isEqualTo(401);
        assertThat(post.getRequest()).isNull();
    }

    @Test
    void blankKeyFailsStartup() {
        new ApplicationContextRunner()
                .withUserConfiguration(SecurityConfiguration.class)
                .withPropertyValues("security.api-key=   ")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("security.api-key");
                });
        assertThatThrownBy(() -> new ApiKeyProperties(null)).hasMessageContaining("API_KEY");
    }

    @Test
    void configuredKeyRegistersTheFilterOnEveryPathAfterTheRequestIdFilter() {
        new ApplicationContextRunner()
                .withUserConfiguration(SecurityConfiguration.class)
                .withPropertyValues("security.api-key=some-key")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    FilterRegistrationBean<?> registration = context.getBean(FilterRegistrationBean.class);
                    assertThat(registration.getUrlPatterns()).containsExactly("/*");
                    assertThat(registration.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 10);
                    assertThat(context.getBean(ApiKeyProperties.class).toString())
                            .doesNotContain("some-key");
                });
    }

    private static MockHttpServletRequest request(String path, String key) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        if (key != null) {
            request.addHeader(ApiKeyFilter.HEADER, key);
        }
        return request;
    }

    private MockHttpServletResponse run(MockHttpServletRequest request, MockFilterChain chain) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }
}
