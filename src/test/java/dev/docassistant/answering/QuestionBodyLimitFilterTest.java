package dev.docassistant.answering;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class QuestionBodyLimitFilterTest {

    private static final int LIMIT = QuestionBodyLimitFilter.LIMIT_BYTES;

    private final QuestionBodyLimitFilter filter = new QuestionBodyLimitFilter();

    @Test
    void aBodyExactlyAtTheLimitIsPassedOnIntact() throws Exception {
        byte[] body = filled(LIMIT);
        MockHttpServletRequest request = post(body);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        HttpServletRequest passed = (HttpServletRequest) chain.getRequest();
        assertThat(passed).isNotNull();
        assertThat(passed.getInputStream().readAllBytes()).isEqualTo(body);
        assertThat(passed.getContentLengthLong()).isEqualTo(LIMIT);
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void aSmallJsonBodyCanBeReadAsTextToo() throws Exception {
        byte[] body = "{\"question\":\"When?\"}".getBytes(StandardCharsets.UTF_8);
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(post(body), new MockHttpServletResponse(), chain);

        HttpServletRequest passed = (HttpServletRequest) chain.getRequest();
        assertThat(passed.getReader().readLine()).isEqualTo("{\"question\":\"When?\"}");
        assertThat(passed.getContentLength()).isEqualTo(body.length);
    }

    @Test
    void aDeclaredLengthOverTheLimitIsRejectedWithoutReading() throws Exception {
        MockHttpServletRequest request = post(filled(LIMIT + 1));
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertMalformed(response);
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void aChunkedBodyWithNoLengthIsCutOffAtTheLimit() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/questions") {
            @Override
            public long getContentLengthLong() {
                return -1;
            }

            @Override
            public int getContentLength() {
                return -1;
            }
        };
        request.setContent(filled(LIMIT + 500));
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertMalformed(response);
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void otherMethodsAreNotFiltered() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/questions");
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isSameAs(request);
    }

    private static void assertMalformed(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentType()).startsWith("application/problem+json");
        JsonNode body = new ObjectMapper().readTree(response.getContentAsString());
        assertThat(body.get("code").asText()).isEqualTo("MALFORMED_REQUEST");
        assertThat(body.get("status").asInt()).isEqualTo(400);
        assertThat(response.getContentAsString()).doesNotContain("xxxx");
    }

    private static MockHttpServletRequest post(byte[] body) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/questions");
        request.setContentType("application/json");
        request.setContent(body);
        return request;
    }

    private static byte[] filled(int size) {
        byte[] bytes = new byte[size];
        Arrays.fill(bytes, (byte) 'x');
        return bytes;
    }
}
