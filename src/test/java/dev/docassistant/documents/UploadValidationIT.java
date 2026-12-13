package dev.docassistant.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

import com.fasterxml.jackson.databind.JsonNode;
import dev.docassistant.fixtures.TestPdfs;
import dev.docassistant.ingestion.IngestionQueue;
import dev.docassistant.support.ApiCalls;
import dev.docassistant.support.PostgresIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The upload checks end to end with the limit set to 1 MB (AC2.3, AC2.4; BR11.1-BR11.4; NFR7.6, NFR7.7): every
 * rejection answers its code and leaves no row and no file behind.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = "ingestion.max-upload-size=1MB")
class UploadValidationIT extends PostgresIntegrationTest {

    private static final int MB = 1024 * 1024;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    UploadStore uploads;

    @Autowired
    IngestionQueue queue;

    @BeforeEach
    void clean() throws Exception {
        ApiCalls.awaitIdle(queue, Duration.ofSeconds(30));
        jdbc.sql("DELETE FROM documents").update();
    }

    @Test
    void aPdfJustUnderTheLimitIsAccepted() throws Exception {
        MvcResult result = ApiCalls.uploadRaw(mvc, "under.pdf", "application/pdf", padded(MB * 9 / 10));

        assertThat(result.getResponse().getStatus()).isEqualTo(202);
        assertThat(ApiCalls.json(result).get("status").asText()).isIn("pending", "processing", "ready", "failed");
    }

    @Test
    void aPdfJustOverTheLimitIs413NamingTheLimitAndLeavesNothingBehind() throws Exception {
        assertRejectedLeavingNothing(
                ApiCalls.uploadRaw(mvc, "over.pdf", "application/pdf", padded(MB + MB / 10)), 413, "FILE_TOO_LARGE");
    }

    @Test
    void theDeclaredTypeIsIgnoredSoAnOctetStreamPdfIsAccepted() throws Exception {
        MvcResult result = ApiCalls.uploadRaw(
                mvc, "binary.bin", "application/octet-stream", TestPdfs.pdf(List.of("Octet stream sample.")));

        assertThat(result.getResponse().getStatus()).isEqualTo(202);
    }

    @Test
    void aRenamedDocxIs415AndLeavesNothingBehind() throws Exception {
        byte[] docx = "PK\u0003\u0004word/document.xml".getBytes(StandardCharsets.ISO_8859_1);

        assertRejectedLeavingNothing(
                ApiCalls.uploadRaw(mvc, "report.pdf", "application/pdf", docx), 415, "UNSUPPORTED_MEDIA_TYPE");
    }

    @Test
    void anEmptyFileIs400AndLeavesNothingBehind() throws Exception {
        assertRejectedLeavingNothing(
                ApiCalls.uploadRaw(mvc, "empty.pdf", "application/pdf", new byte[0]), 400, "EMPTY_UPLOAD");
    }

    @Test
    void anUploadWithoutAFilePartIs400AndLeavesNothingBehind() throws Exception {
        MvcResult result = mvc.perform(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("attachment", "a.pdf", "application/pdf", new byte[] {1}))
                        .header("X-API-Key", API_KEY))
                .andReturn();

        assertRejectedLeavingNothing(result, 400, "MISSING_FILE");
    }

    private void assertRejectedLeavingNothing(MvcResult result, int status, String code) throws Exception {
        Set<Path> before = queuedFiles();
        assertThat(result.getResponse().getStatus()).isEqualTo(status);
        JsonNode body = ApiCalls.json(result);
        assertThat(body.get("code").asText()).isEqualTo(code);
        if (code.equals("FILE_TOO_LARGE")) {
            assertThat(body.get("detail").asText()).isEqualTo("The file is larger than the 1 MB limit.");
        }
        assertThat(jdbc.sql("SELECT count(*) FROM documents")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(queuedFiles()).isSubsetOf(before);
        assertThat(queuedFiles()).isEmpty();
    }

    private Set<Path> queuedFiles() throws Exception {
        if (!Files.isDirectory(uploads.directory())) {
            return Set.of();
        }
        try (Stream<Path> files = Files.walk(uploads.directory())) {
            return files.filter(Files::isRegularFile).collect(Collectors.toSet());
        }
    }

    /** A real one-page PDF followed by a PDF comment that pads it to {@code size} bytes. */
    private static byte[] padded(int size) {
        byte[] pdf = TestPdfs.pdf(List.of("Size limit sample page."));
        byte[] bytes = new byte[size];
        System.arraycopy(pdf, 0, bytes, 0, pdf.length);
        bytes[pdf.length] = '\n';
        bytes[pdf.length + 1] = '%';
        for (int i = pdf.length + 2; i < size; i++) {
            bytes[i] = 'x';
        }
        return bytes;
    }
}
