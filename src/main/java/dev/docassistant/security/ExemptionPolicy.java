package dev.docassistant.security;

import java.util.List;
import java.util.Set;

/**
 * The fixed list of requests that need no API key, and nothing else decides it (BR16.3, NFR7.10, NFR7.11,
 * ADR-006). There is no setting that adds an entry; a test compares the list with the five entries exactly.
 *
 * <p>A request is exempt only when all three hold:
 *
 * <ol>
 *   <li>the method is {@code GET} or {@code HEAD} (reading only);
 *   <li>the raw request address is plain: no path parameters ({@code ;}), no percent-encoding, no backslash, no
 *       empty segment (doubled slash) and no {@code .} or {@code ..} segment, so the container's routing and
 *       this decision cannot disagree about which path was asked for;
 *   <li>the container-normalized path within the application equals an exact entry, case included, or starts
 *       with the one prefix entry.
 * </ol>
 *
 * Any failure means "not exempt", so the key is required: the policy fails closed.
 */
public final class ExemptionPolicy {

    /** The health answer (BR16.3). */
    public static final String HEALTH = "/actuator/health";

    /** The exact paths of the list: health, the API description and its Swagger UI configuration, the UI page. */
    public static final List<String> EXACT_PATHS =
            List.of(HEALTH, "/v3/api-docs", "/v3/api-docs/swagger-config", "/swagger-ui.html");

    /** The one prefix entry: Swagger UI's own static files. */
    public static final String PREFIX = "/swagger-ui/";

    private static final Set<String> METHODS = Set.of("GET", "HEAD");

    private final Set<String> exactPaths;
    private final String prefix;

    private ExemptionPolicy(Set<String> exactPaths, String prefix) {
        this.exactPaths = Set.copyOf(exactPaths);
        this.prefix = prefix;
    }

    /** The five-entry list of BR16.3. */
    public static ExemptionPolicy standard() {
        return new ExemptionPolicy(Set.copyOf(EXACT_PATHS), PREFIX);
    }

    /** A custom list, for tests of the filter. A null prefix means no prefix entry. */
    static ExemptionPolicy of(Set<String> exactPaths, String prefix) {
        return new ExemptionPolicy(exactPaths, prefix);
    }

    /**
     * @param method the request method, exactly as sent
     * @param rawUri the raw request URI
     * @param pathWithinApplication the container-normalized path (path parameters removed, decoded, slashes
     *     collapsed)
     */
    public boolean isExempt(String method, String rawUri, String pathWithinApplication) {
        if (method == null || !METHODS.contains(method) || !isPlain(rawUri) || pathWithinApplication == null) {
            return false;
        }
        return exactPaths.contains(pathWithinApplication)
                || (prefix != null && pathWithinApplication.startsWith(prefix));
    }

    /** True when the raw URI cannot be read differently by the container than by a string compare. */
    static boolean isPlain(String rawUri) {
        if (rawUri == null
                || !rawUri.startsWith("/")
                || rawUri.indexOf(';') >= 0
                || rawUri.indexOf('%') >= 0
                || rawUri.indexOf('\\') >= 0) {
            return false;
        }
        String[] segments = rawUri.substring(1).split("/", -1);
        for (int i = 0; i < segments.length; i++) {
            String segment = segments[i];
            boolean last = i == segments.length - 1;
            if ((segment.isEmpty() && !last) || segment.equals(".") || segment.equals("..")) {
                return false;
            }
        }
        return true;
    }
}
