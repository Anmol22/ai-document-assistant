package dev.docassistant.operations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.ServletException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

@ExtendWith(OutputCaptureExtension.class)
class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();

    @AfterEach
    void clearContext() {
        MDC.clear();
    }

    @Test
    void aWellFormedCallerIdIsKeptSetOnTheResponseAndSeenByTheChain() throws Exception {
        MockHttpServletRequest request = request("trace-42.A_b");
        List<String> seenInContext = new ArrayList<>();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> seenInContext.add(MDC.get(RequestIdFilter.MDC_KEY)));

        assertThat(response.getHeader(RequestIdFilter.HEADER)).isEqualTo("trace-42.A_b");
        assertThat(request.getAttribute(RequestIdFilter.ATTRIBUTE)).isEqualTo("trace-42.A_b");
        assertThat(seenInContext).containsExactly("trace-42.A_b");
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void anIdOfExactlySixtyFourCharactersIsKept() throws Exception {
        String id = "a".repeat(64);

        MockHttpServletResponse response = run(request(id));

        assertThat(response.getHeader(RequestIdFilter.HEADER)).isEqualTo(id);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "line\nbreak",
                "carriage\rreturn",
                "has\"quote",
                "has space",
                "semi;colon",
                "unicode-é",
                "{json:1}",
                "a,b",
                ""
            })
    void aMalformedCallerIdIsReplacedAndNeverEchoedOrLogged(String hostile, CapturedOutput output) throws Exception {
        MockHttpServletResponse response = run(request(hostile));

        String used = response.getHeader(RequestIdFilter.HEADER);
        assertThat(used).isNotEqualTo(hostile);
        assertThat(RequestIdFilter.isValid(used)).isTrue();
        if (!hostile.isEmpty()) {
            assertThat(output.getAll()).doesNotContain(hostile);
        }
    }

    @Test
    void aSixtyFiveCharacterIdIsReplaced() throws Exception {
        String tooLong = "b".repeat(65);

        MockHttpServletResponse response = run(request(tooLong));

        assertThat(response.getHeader(RequestIdFilter.HEADER)).isNotEqualTo(tooLong);
        assertThat(RequestIdFilter.isValid(response.getHeader(RequestIdFilter.HEADER)))
                .isTrue();
    }

    @Test
    void aRepeatedHeaderIsReplacedEvenWhenEachValueIsGood() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");
        request.addHeader(RequestIdFilter.HEADER, "first-id");
        request.addHeader(RequestIdFilter.HEADER, "second-id");

        MockHttpServletResponse response = run(request);

        assertThat(response.getHeader(RequestIdFilter.HEADER)).isNotIn("first-id", "second-id");
        assertThat(RequestIdFilter.isValid(response.getHeader(RequestIdFilter.HEADER)))
                .isTrue();
    }

    @Test
    void withoutAHeaderEachRequestGetsItsOwnGeneratedId() throws Exception {
        String first = run(new MockHttpServletRequest("GET", "/x")).getHeader(RequestIdFilter.HEADER);
        String second = run(new MockHttpServletRequest("GET", "/x")).getHeader(RequestIdFilter.HEADER);

        assertThat(RequestIdFilter.isValid(first)).isTrue();
        assertThat(RequestIdFilter.isValid(second)).isTrue();
        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void theHeaderIsSetBeforeTheChainRuns() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        List<String> headerSeenByChain = new ArrayList<>();

        filter.doFilter(
                request("early-id"),
                response,
                (req, res) -> headerSeenByChain.add(((MockHttpServletResponse) res).getHeader(RequestIdFilter.HEADER)));

        assertThat(headerSeenByChain).containsExactly("early-id");
    }

    @Test
    void theContextIsClearedAfterAThrownExceptionAndTheNextRequestOnTheSameThreadDoesNotInheritIt() throws Exception {
        assertThatThrownBy(
                        () -> filter.doFilter(request("first-request"), new MockHttpServletResponse(), (req, res) -> {
                            throw new ServletException("boom");
                        }))
                .isInstanceOf(ServletException.class);
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();

        List<String> secondSeen = new ArrayList<>();
        MockHttpServletResponse second = new MockHttpServletResponse();
        filter.doFilter(
                new MockHttpServletRequest("GET", "/x"), second, (req, res) -> secondSeen.add(MDC.get("requestId")));

        assertThat(secondSeen).hasSize(1);
        assertThat(secondSeen.get(0)).isNotEqualTo("first-request").isEqualTo(second.getHeader("X-Request-Id"));
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void aLogLineWrittenInsideTheChainCarriesTheId(CapturedOutput output) throws Exception {
        org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger("request-id-test");

        filter.doFilter(
                request("log-id-9"),
                new MockHttpServletResponse(),
                (req, res) -> log.info("inside={}", MDC.get(RequestIdFilter.MDC_KEY)));

        assertThat(output.getAll()).contains("inside=log-id-9");
    }

    @Test
    void validityRuleCoversTheAllowedAlphabetOnly() {
        assertThat(RequestIdFilter.isValid("Az09._-")).isTrue();
        assertThat(RequestIdFilter.isValid(null)).isFalse();
        assertThat(RequestIdFilter.isValid("")).isFalse();
        assertThat(RequestIdFilter.isValid("a/b")).isFalse();
        assertThat(RequestIdFilter.isValid(RequestIdFilter.generate())).isTrue();
    }

    private MockHttpServletResponse run(MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    private static MockHttpServletRequest request(String id) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");
        request.addHeader(RequestIdFilter.HEADER, id);
        return request;
    }
}
