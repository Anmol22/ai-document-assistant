package dev.docassistant.evaluation.run;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Random;

/** Eight random hexadecimal characters chosen once per run, used in every request id the run sends (NFR8.23). */
public final class RunTag {

    private static final SecureRandom RANDOM = new SecureRandom();

    private RunTag() {}

    public static String random() {
        return random(RANDOM);
    }

    public static String random(Random random) {
        byte[] bytes = new byte[4];
        random.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /** The request id of one call: {@code eval-<tag>-<part>}, at most 24 characters from {@code A-Za-z0-9-}. */
    public static String requestId(String tag, String part) {
        return "eval-" + tag + "-" + part;
    }
}
