package dev.docassistant.ingestion;

import jakarta.servlet.MultipartConfigElement;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

/**
 * The servlet multipart limits, derived from {@code ingestion.max-upload-size} so the two can never drift
 * (BR11.2; security-design §3–§4; infrastructure-specification §2–§3).
 *
 * <ul>
 *   <li>The spool lives in {@code <uploadTempDir>/multipart}, on the same file system as the queued files, so
 *       moving an accepted upload is a rename.
 *   <li>{@code fileSizeThreshold = 0}: an upload body never sits in the heap.
 *   <li>{@code maxFileSize = maxUploadSize}; {@code maxRequestSize = maxUploadSize + 1 MB} for the multipart
 *       framing, so an upload at the limit is never refused by the container first.
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class IngestionWebConfiguration {

    static final DataSize REQUEST_OVERHEAD = DataSize.ofMegabytes(1);

    @Bean
    MultipartConfigElement multipartConfigElement(IngestionProperties properties) {
        Path location = spoolDirectory(properties);
        try {
            Files.createDirectories(location);
        } catch (IOException e) {
            throw new UncheckedIOException(
                    "The multipart spool directory under ingestion.upload-temp-dir (INGESTION_UPLOAD_TEMP_DIR) "
                            + "could not be created",
                    e);
        }
        long maxFile = properties.maxUploadSize().toBytes();
        return new MultipartConfigElement(location.toString(), maxFile, maxFile + REQUEST_OVERHEAD.toBytes(), 0);
    }

    static Path spoolDirectory(IngestionProperties properties) {
        return properties.uploadTempDir().resolve("multipart");
    }
}
