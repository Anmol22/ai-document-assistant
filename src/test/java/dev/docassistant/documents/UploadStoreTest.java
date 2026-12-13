package dev.docassistant.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

/** The upload store's path, move, open, delete and sweep behaviour (security-design §1, §3; BR13.1, BR14.2). */
class UploadStoreTest {

    private static final byte[] PDF = "%PDF-1.7 public sample".getBytes(StandardCharsets.US_ASCII);

    @TempDir
    Path root;

    private Path directory;
    private UploadStore store;

    @BeforeEach
    void setUp() {
        directory = root.resolve("uploads");
        store = new UploadStore(directory);
    }

    @Test
    void hostileFileNamesNeverReachThePath() {
        List<String> hostile = List.of("../../etc/passwd.pdf", "CON.pdf", "a/b.pdf", "x".repeat(300) + ".pdf");
        for (String name : hostile) {
            UUID id = UUID.randomUUID();
            store.moveIn(new MockMultipartFile("file", name, "application/pdf", PDF), id);

            Path stored = store.pathFor(id);
            assertThat(stored.getParent()).isEqualTo(directory.toAbsolutePath().normalize());
            assertThat(stored.getFileName()).hasToString(id + ".pdf");
            assertThat(stored.toString()).doesNotContain("passwd").doesNotContain("CON.pdf");
        }
        try (var files = Files.list(directory)) {
            assertThat(files.filter(Files::isRegularFile).count()).isEqualTo(hostile.size());
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void moveOpenAndDeleteRoundTripTheBytes() throws IOException {
        UUID id = UUID.randomUUID();

        store.moveIn(new MockMultipartFile("file", "a.pdf", "application/pdf", PDF), id);
        Path opened = store.open(id);

        assertThat(Files.readAllBytes(opened)).isEqualTo(PDF);
        store.delete(id);
        assertThat(opened).doesNotExist();
    }

    @Test
    void deletingTwiceOrDeletingNothingIsHarmless() {
        UUID id = UUID.randomUUID();
        store.moveIn(new MockMultipartFile("file", "a.pdf", "application/pdf", PDF), id);

        store.delete(id);
        assertThatCode(() -> store.delete(id)).doesNotThrowAnyException();
        assertThatCode(() -> store.delete(UUID.randomUUID())).doesNotThrowAnyException();
    }

    @Test
    void openingAMissingFileThrowsUploadMissing() {
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> store.open(id))
                .isInstanceOf(UploadMissingException.class)
                .hasMessageContaining(id.toString());
    }

    @Test
    void aFailedMoveIsAStorageExceptionWithAConstantMessage() {
        MockMultipartFile broken = new MockMultipartFile("file", "secret-name.pdf", "application/pdf", PDF) {
            @Override
            public InputStream getInputStream() throws IOException {
                throw new IOException("disk full at /secret/path");
            }
        };

        assertThatThrownBy(() -> store.moveIn(broken, UUID.randomUUID()))
                .isInstanceOf(UploadStorageException.class)
                .hasMessage("The upload could not be stored");
    }

    @Test
    void sweepDeletesEveryLeftoverFileIncludingNestedSpoolFilesAndKeepsTheDirectories() throws IOException {
        store.ensureDirectories();
        Files.write(directory.resolve(UUID.randomUUID() + ".pdf"), PDF);
        Files.write(directory.resolve(UUID.randomUUID() + ".pdf"), PDF);
        Files.write(directory.resolve("multipart").resolve("upload_1.tmp"), PDF);
        Path nested = Files.createDirectories(directory.resolve("multipart").resolve("nested"));
        Files.write(nested.resolve("upload_2.tmp"), PDF);

        UploadStore.SweepResult result = store.sweep();

        assertThat(result).isEqualTo(new UploadStore.SweepResult(4, 0));
        assertThat(directory.resolve("multipart")).isDirectory();
        try (var left = Files.walk(directory)) {
            assertThat(left.filter(Files::isRegularFile).toList()).isEmpty();
        }
    }

    @Test
    void sweepOfAMissingDirectoryCountsNothing() {
        assertThat(store.sweep()).isEqualTo(new UploadStore.SweepResult(0, 0));
    }

    @Test
    void ensureDirectoriesCreatesTheStoreAndTheSpoolAndIsRepeatable() {
        store.ensureDirectories();
        store.ensureDirectories();

        assertThat(directory).isDirectory();
        assertThat(directory.resolve("multipart")).isDirectory();
        assertThat(store.directory()).isEqualTo(directory.toAbsolutePath().normalize());
    }

    @Test
    void ensureDirectoriesFailsWhenTheDirectoryCannotBeCreated() throws IOException {
        Path blocker = Files.write(root.resolve("not-a-directory"), PDF);
        UploadStore blocked = new UploadStore(blocker.resolve("uploads"));

        assertThatThrownBy(blocked::ensureDirectories)
                .isInstanceOf(java.io.UncheckedIOException.class)
                .hasMessageContaining("ingestion.upload-temp-dir");
    }

    @Test
    void pathForRejectsANullId() {
        assertThatThrownBy(() -> store.pathFor(null)).isInstanceOf(NullPointerException.class);
    }
}
