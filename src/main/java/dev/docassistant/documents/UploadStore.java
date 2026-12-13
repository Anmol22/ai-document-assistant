package dev.docassistant.documents;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.multipart.MultipartFile;

/**
 * The only class that builds a file-system path for an upload (security-design §1, §3; BR13.1, BR13.2).
 *
 * <ul>
 *   <li>A queued upload lives at {@code <directory>/<documentId>.pdf}. The path is derived from the
 *       server-generated document ID only; the uploaded file name never reaches {@link Path}, {@code File} or a
 *       resource (NFR7.5).
 *   <li>The multipart spool is {@code <directory>/multipart}; {@link #sweep()} empties both at startup.
 *   <li>Failures are logged by document ID and exception class name only; messages can quote paths.
 * </ul>
 */
public class UploadStore {

    static final String SPOOL = "multipart";
    private static final String SUFFIX = ".pdf";
    private static final Logger LOG = LoggerFactory.getLogger(UploadStore.class);
    private static final Set<PosixFilePermission> OWNER_ONLY = PosixFilePermissions.fromString("rwx------");

    private final Path directory;
    private final Path spool;

    /** How many leftover files a sweep deleted and how many it could not delete. */
    public record SweepResult(int deleted, int failed) {}

    public UploadStore(Path directory) {
        this.directory =
                Objects.requireNonNull(directory, "directory").toAbsolutePath().normalize();
        this.spool = this.directory.resolve(SPOOL);
    }

    /** The queued file of this document. Takes no string, so no request value can shape the path. */
    public Path pathFor(UUID documentId) {
        Objects.requireNonNull(documentId, "documentId");
        Path path = directory.resolve(documentId + SUFFIX).normalize();
        if (!path.startsWith(directory) || !path.getParent().equals(directory)) {
            throw new IllegalStateException("Resolved upload path left the upload directory");
        }
        return path;
    }

    /** The upload directory (absolute, normalised). */
    public Path directory() {
        return directory;
    }

    /**
     * Moves the accepted upload to its queued file. With the spool on the same file system this is a rename
     * (performance-design §1).
     *
     * @throws UploadStorageException when the file cannot be written
     */
    public void moveIn(MultipartFile file, UUID documentId) {
        try {
            Files.createDirectories(directory);
            file.transferTo(pathFor(documentId));
        } catch (IOException | RuntimeException e) {
            LOG.error(
                    "upload.store.failed documentId={} error={}",
                    documentId,
                    e.getClass().getSimpleName());
            throw new UploadStorageException(e);
        }
    }

    /**
     * The queued file of this document, for the ingestion worker.
     *
     * @throws UploadMissingException when there is none (a delete got there first, or a sweep)
     */
    public Path open(UUID documentId) {
        Path path = pathFor(documentId);
        if (!Files.isRegularFile(path)) {
            throw new UploadMissingException(documentId);
        }
        return path;
    }

    /** Deletes the queued file if there is one. Idempotent; never throws (BR13.2). */
    public void delete(UUID documentId) {
        try {
            Files.deleteIfExists(pathFor(documentId));
        } catch (IOException | RuntimeException e) {
            // A leftover is swept at the next startup (BR14.2).
            LOG.warn(
                    "upload.delete.failed documentId={} error={}",
                    documentId,
                    e.getClass().getSimpleName());
        }
    }

    /**
     * Deletes every regular file under the upload directory, the multipart spool included, recursively.
     * Directories are kept. A file that cannot be deleted is counted, not thrown (BR14.2).
     */
    public SweepResult sweep() {
        if (!Files.isDirectory(directory)) {
            return new SweepResult(0, 0);
        }
        int[] counts = {0, 0};
        try {
            Files.walkFileTree(directory, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                    if (attributes.isRegularFile()) {
                        try {
                            Files.delete(file);
                            counts[0]++;
                        } catch (IOException e) {
                            counts[1]++;
                        }
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException e) {
                    counts[1]++;
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            LOG.warn("upload.sweep.failed error={}", e.getClass().getSimpleName());
            counts[1]++;
        }
        return new SweepResult(counts[0], counts[1]);
    }

    /**
     * Creates the upload directory and the multipart spool if missing, owner-only ({@code rwx------}) where the
     * file system supports POSIX permissions (security-design §3).
     *
     * @throws UncheckedIOException when a directory cannot be created; startup then fails (BR14.2)
     */
    public void ensureDirectories() {
        for (Path dir : new Path[] {directory, spool}) {
            try {
                Files.createDirectories(dir);
                if (Files.getFileStore(dir).supportsFileAttributeView("posix")) {
                    Files.setPosixFilePermissions(dir, OWNER_ONLY);
                } else {
                    LOG.debug("upload.dir.permissions skipped=no_posix");
                }
            } catch (IOException e) {
                throw new UncheckedIOException(
                        "The upload directory (ingestion.upload-temp-dir, INGESTION_UPLOAD_TEMP_DIR) could not be "
                                + "created",
                        e);
            }
        }
    }
}
