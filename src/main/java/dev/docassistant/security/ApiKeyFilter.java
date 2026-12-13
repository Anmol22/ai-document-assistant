package dev.docassistant.security;

import dev.docassistant.operations.ErrorCode;
import dev.docassistant.operations.ProblemRenderer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

/**
 * Requires the {@code X-API-Key} header (BR5.3, BR16.1, NFR7.1). The comparison is constant-time ({@link
 * MessageDigest#isEqual}). A missing or wrong key gets one fixed {@code 401} answer in the standard error body
 * (code {@code UNAUTHORIZED}) that is the same bytes whatever was wrong, and carries no {@code WWW-Authenticate}
 * challenge (BR16.4, NFR7.12). The log line records the method and whether a key was present, never the key,
 * the path or the query string (NFR8.21).
 *
 * <p>The filter fails closed: it checks every request, and only the {@link ExemptionPolicy}'s fixed list skips
 * the check.
 */
public class ApiKeyFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-API-Key";

    private static final Logger LOG = LoggerFactory.getLogger(ApiKeyFilter.class);
    private static final Set<String> KNOWN_METHODS =
            Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "TRACE");

    private final byte[] expectedKey;
    private final ExemptionPolicy exemptions;

    public ApiKeyFilter(ApiKeyProperties properties) {
        this(properties, ExemptionPolicy.standard());
    }

    public ApiKeyFilter(ApiKeyProperties properties, ExemptionPolicy exemptions) {
        this.expectedKey = properties.apiKey().getBytes(StandardCharsets.UTF_8);
        this.exemptions = exemptions;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return exemptions.isExempt(
                request.getMethod(),
                request.getRequestURI(),
                UrlPathHelper.defaultInstance.getPathWithinApplication(request));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String presented = request.getHeader(HEADER);
        if (presented == null || !MessageDigest.isEqual(expectedKey, presented.getBytes(StandardCharsets.UTF_8))) {
            LOG.warn("request.unauthorized method={} keyPresent={}", loggableMethod(request), presented != null);
            ProblemRenderer.write(request, response, ErrorCode.UNAUTHORIZED);
            return;
        }
        chain.doFilter(request, response);
    }

    /** The method is caller input: only a standard one is logged. */
    private static String loggableMethod(HttpServletRequest request) {
        String method = request.getMethod();
        return method != null && KNOWN_METHODS.contains(method) ? method : "other";
    }
}
