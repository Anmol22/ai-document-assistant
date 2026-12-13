package dev.docassistant.ingestion;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Whether bytes are a PDF: the signature {@code %PDF-} appears within the first 1,024 bytes (BR11.3; NFR7.7).
 * The declared content type and the file extension play no part.
 */
public final class PdfSignature {

    /** How many leading bytes are searched. */
    public static final int WINDOW = 1024;

    private static final byte[] SIGNATURE = "%PDF-".getBytes(StandardCharsets.US_ASCII);

    private PdfSignature() {}

    /** Reads at most {@link #WINDOW} bytes of the stream (the caller closes it) and looks for the signature. */
    public static boolean matches(InputStream in) throws IOException {
        byte[] head = in.readNBytes(WINDOW);
        return indexOf(head, head.length) >= 0;
    }

    private static int indexOf(byte[] data, int length) {
        outer:
        for (int i = 0; i + SIGNATURE.length <= length; i++) {
            for (int j = 0; j < SIGNATURE.length; j++) {
                if (data[i + j] != SIGNATURE[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
