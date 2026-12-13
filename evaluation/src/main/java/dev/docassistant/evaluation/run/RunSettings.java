package dev.docassistant.evaluation.run;

import dev.docassistant.evaluation.CouldNotRunException;
import dev.docassistant.evaluation.client.ApiKey;
import dev.docassistant.evaluation.client.ServiceClient;
import java.time.Duration;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Where to run and how long to wait, read from the environment at the start of a run (BR21.1). A problem names the
 * setting, never its value.
 */
public record RunSettings(String baseUrl, ApiKey apiKey, int readyTimeoutSeconds, int questionTimeoutSeconds) {

    public static final String DEFAULT_BASE_URL = "http://127.0.0.1:8080";
    public static final int DEFAULT_READY_TIMEOUT_SECONDS = 600;
    public static final int MIN_READY_TIMEOUT_SECONDS = 30;
    public static final int DEFAULT_QUESTION_TIMEOUT_SECONDS = 90;
    public static final int MIN_QUESTION_TIMEOUT_SECONDS = 20;

    private static final Pattern SECONDS = Pattern.compile("[0-9]{1,6}");

    public static RunSettings fromEnvironment(Map<String, String> env) {
        String rawBase = env.get("BASE_URL");
        String baseUrl = rawBase == null || rawBase.isBlank() ? DEFAULT_BASE_URL : rawBase.strip();
        try {
            baseUrl = ServiceClient.normaliseBase(baseUrl);
        } catch (IllegalArgumentException e) {
            throw new CouldNotRunException("BASE_URL is not a valid http or https address");
        }
        String rawKey = env.get("API_KEY");
        if (rawKey == null || rawKey.isBlank()) {
            throw new CouldNotRunException("API_KEY is not set");
        }
        int ready = seconds(env, "READY_TIMEOUT", DEFAULT_READY_TIMEOUT_SECONDS, MIN_READY_TIMEOUT_SECONDS);
        int question = seconds(env, "QUESTION_TIMEOUT", DEFAULT_QUESTION_TIMEOUT_SECONDS, MIN_QUESTION_TIMEOUT_SECONDS);
        return new RunSettings(baseUrl, new ApiKey(rawKey.strip()), ready, question);
    }

    private static int seconds(Map<String, String> env, String name, int defaultValue, int minimum) {
        String raw = env.get(name);
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        String text = raw.strip();
        if (!SECONDS.matcher(text).matches() || Integer.parseInt(text) < minimum) {
            throw new CouldNotRunException(name + " must be a whole number of seconds, at least " + minimum);
        }
        return Integer.parseInt(text);
    }

    public Duration readyTimeout() {
        return Duration.ofSeconds(readyTimeoutSeconds);
    }

    public Duration questionTimeout() {
        return Duration.ofSeconds(questionTimeoutSeconds);
    }

    @Override
    public String toString() {
        return "RunSettings[baseUrl=" + baseUrl + ", apiKey=" + apiKey + ", readyTimeoutSeconds=" + readyTimeoutSeconds
                + ", questionTimeoutSeconds=" + questionTimeoutSeconds + "]";
    }
}
