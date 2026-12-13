package dev.docassistant.ingestion;

import java.nio.file.Path;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * Chunking, upload and background-processing settings (entities.md: IngestionSettings). Every value is
 * validated here, so a bad value fails startup with an error that names the setting.
 *
 * @param chunkSize target chunk length in characters
 * @param chunkOverlap overlap between consecutive chunks of one page, smaller than {@code chunkSize}
 * @param concurrency documents processed in parallel, 1 or 2 (NFR6.1; infrastructure-specification §1: each
 *     extra worker needs about 600 MB more container memory)
 * @param maxUploadSize the largest accepted upload; the multipart limits are derived from it (BR11.2)
 * @param uploadTempDir where accepted uploads wait for a worker, and the parent of the multipart spool
 *     (BR13.1); defaults to {@code ${java.io.tmpdir}/docassistant-uploads}
 * @param maxPages the most pages a PDF may have, checked before any text is extracted (ADR-0006)
 * @param maxExtractedChars the most characters extraction may produce for one PDF (ADR-0006)
 * @param extractionTimeout how long extraction of one PDF may take (ADR-0006)
 */
@ConfigurationProperties("ingestion")
public record IngestionProperties(
        @DefaultValue("1000") int chunkSize,
        @DefaultValue("150") int chunkOverlap,
        @DefaultValue("1") int concurrency,
        @DefaultValue("50MB") DataSize maxUploadSize,
        Path uploadTempDir,
        @DefaultValue("2000") int maxPages,
        @DefaultValue("20000000") long maxExtractedChars,
        @DefaultValue("5m") Duration extractionTimeout) {

    /** The highest supported {@code ingestion.concurrency} (infrastructure-specification §1). */
    public static final int MAX_CONCURRENCY = 2;

    public IngestionProperties {
        if (chunkOverlap < 0 || chunkOverlap >= chunkSize) {
            throw new IllegalArgumentException(
                    "ingestion.chunk-overlap must be >= 0 and smaller than ingestion.chunk-size");
        }
        if (concurrency < 1 || concurrency > MAX_CONCURRENCY) {
            throw new IllegalArgumentException(
                    "ingestion.concurrency must be between 1 and " + MAX_CONCURRENCY + " (INGESTION_CONCURRENCY)");
        }
        if (maxUploadSize == null || maxUploadSize.toBytes() <= 0) {
            throw new IllegalArgumentException("ingestion.max-upload-size must be > 0 (INGESTION_MAX_UPLOAD_SIZE)");
        }
        if (uploadTempDir == null || uploadTempDir.toString().isBlank()) {
            uploadTempDir = defaultUploadTempDir();
        }
        uploadTempDir = uploadTempDir.toAbsolutePath().normalize();
        if (maxPages <= 0) {
            throw new IllegalArgumentException("ingestion.max-pages must be > 0 (INGESTION_MAX_PAGES)");
        }
        if (maxExtractedChars <= 0) {
            throw new IllegalArgumentException(
                    "ingestion.max-extracted-chars must be > 0 (INGESTION_MAX_EXTRACTED_CHARS)");
        }
        if (extractionTimeout == null || extractionTimeout.isNegative() || extractionTimeout.isZero()) {
            throw new IllegalArgumentException(
                    "ingestion.extraction-timeout must be > 0 (INGESTION_EXTRACTION_TIMEOUT)");
        }
    }

    /** {@code ${java.io.tmpdir}/docassistant-uploads}. */
    public static Path defaultUploadTempDir() {
        return Path.of(System.getProperty("java.io.tmpdir"), "docassistant-uploads");
    }

    /** The three hostile-PDF limits as one value for the extractor. */
    public ExtractionLimits extractionLimits() {
        return new ExtractionLimits(maxPages, maxExtractedChars, extractionTimeout);
    }
}
