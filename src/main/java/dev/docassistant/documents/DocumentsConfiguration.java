package dev.docassistant.documents;

import dev.docassistant.ingestion.IngestionProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The upload store over {@code ingestion.upload-temp-dir} (BR13.1). u1's unbounded {@code ingestionExecutor}
 * is gone: the {@code IngestionQueue} runs ingestion now.
 */
@Configuration(proxyBeanMethods = false)
class DocumentsConfiguration {

    @Bean
    UploadStore uploadStore(IngestionProperties properties) {
        return new UploadStore(properties.uploadTempDir());
    }
}
