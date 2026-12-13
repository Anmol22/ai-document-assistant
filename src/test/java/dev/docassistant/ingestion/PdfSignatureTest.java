package dev.docassistant.ingestion;

import static org.assertj.core.api.Assertions.assertThat;

import dev.docassistant.fixtures.TestPdfs;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** The {@code %PDF-} signature within the first 1,024 bytes decides (BR11.3; security-design §2). */
class PdfSignatureTest {

    private static final byte[] SIGNATURE = "%PDF-1.7".getBytes(StandardCharsets.US_ASCII);

    @Test
    void aRealPdfMatches() throws IOException {
        assertThat(matches(TestPdfs.pdf(List.of("page")))).isTrue();
    }

    @Test
    void aRenamedDocxIsAZipAndDoesNotMatch() throws IOException {
        byte[] zip = new byte[2048];
        zip[0] = 'P';
        zip[1] = 'K';
        zip[2] = 3;
        zip[3] = 4;

        assertThat(matches(zip)).isFalse();
    }

    @Test
    void aPngDoesNotMatch() throws IOException {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R'};

        assertThat(matches(png)).isFalse();
    }

    @Test
    void theSignatureMatchesAtOffsetZeroAndAt900() throws IOException {
        assertThat(matches(withSignatureAt(0))).isTrue();
        assertThat(matches(withSignatureAt(900))).isTrue();
        assertThat(matches(withSignatureAt(PdfSignature.WINDOW - 5))).isTrue();
    }

    @Test
    void theSignatureBeyondTheFirstKilobyteDoesNotMatch() throws IOException {
        assertThat(matches(withSignatureAt(1_100))).isFalse();
        assertThat(matches(withSignatureAt(PdfSignature.WINDOW - 4))).isFalse();
    }

    @Test
    void anEmptyOrTinyStreamDoesNotMatch() throws IOException {
        assertThat(matches(new byte[0])).isFalse();
        assertThat(matches("%PDF".getBytes(StandardCharsets.US_ASCII))).isFalse();
    }

    @Test
    void atMostTheWindowIsRead() throws IOException {
        AtomicInteger read = new AtomicInteger();
        InputStream endless = new InputStream() {
            @Override
            public int read() {
                read.incrementAndGet();
                return 'x';
            }
        };

        assertThat(PdfSignature.matches(endless)).isFalse();
        assertThat(read.get()).isLessThanOrEqualTo(PdfSignature.WINDOW);
    }

    private static boolean matches(byte[] bytes) throws IOException {
        return PdfSignature.matches(new ByteArrayInputStream(bytes));
    }

    private static byte[] withSignatureAt(int offset) {
        byte[] bytes = new byte[offset + SIGNATURE.length + 200];
        java.util.Arrays.fill(bytes, (byte) ' ');
        System.arraycopy(SIGNATURE, 0, bytes, offset, SIGNATURE.length);
        return bytes;
    }
}
