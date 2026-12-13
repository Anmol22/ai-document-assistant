package dev.docassistant.operations;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Gives every request an ID, first thing, before the key check (BR17.1, BR17.2; NFR7.15, NFR8.16, NFR12.16).
 *
 * <p>The caller's {@code X-Request-Id} is used only when the header appears exactly once and matches {@code
 * [A-Za-z0-9._-]{1,64}}; anything else is replaced by a random identifier. A rejected value is never logged and
 * never echoed, so it cannot add a line break, a quote or a field to a log line. The ID goes on the response
 * header before any other work (so a {@code 401} carries it too), into the request attribute {@value
 * #ATTRIBUTE} (so the error renderer and a re-dispatch use the same value, not the thread) and into the
 * logging context under the key {@value #MDC_KEY}, and the logging context entry is removed in a {@code
 * finally}, so the next request on the same thread never inherits it.
 */
public final class RequestIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Request-Id";
    public static final String ATTRIBUTE = "requestId";
    public static final String MDC_KEY = "requestId";

    static final int MAX_LENGTH = 64;

    /** True when the value is 1 to 64 characters from {@code A-Z a-z 0-9 . _ -}. */
    public static boolean isValid(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_LENGTH) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean allowed = (c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || c == '.'
                    || c == '_'
                    || c == '-';
            if (!allowed) {
                return false;
            }
        }
        return true;
    }

    /** A new random identifier (36 characters, so it passes {@link #isValid}). */
    public static String generate() {
        return UUID.randomUUID().toString();
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        // The original dispatch already set the attribute; an async re-dispatch keeps it from there.
        return false;
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String id = idFor(request);
        request.setAttribute(ATTRIBUTE, id);
        response.setHeader(HEADER, id);
        MDC.put(MDC_KEY, id);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
        }
    }

    private static String idFor(HttpServletRequest request) {
        Object existing = request.getAttribute(ATTRIBUTE);
        if (existing instanceof String id && isValid(id)) {
            return id;
        }
        List<String> presented = Collections.list(request.getHeaders(HEADER));
        if (presented.size() == 1 && isValid(presented.get(0))) {
            return presented.get(0);
        }
        return generate();
    }
}
