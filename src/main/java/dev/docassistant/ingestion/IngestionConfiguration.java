package dev.docassistant.ingestion;

import dev.docassistant.documents.UploadStore;
import dev.docassistant.gateway.ModelGateway;
import dev.docassistant.gateway.ModelGatewayProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the ingestion pipeline, its queue and startup recovery. Ingestion batches embeddings with the existing
 * {@code gateway.embedding-batch-size}: the functional spec adds no setting for it.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(IngestionProperties.class)
class IngestionConfiguration {

    @Bean
    Ingestion ingestion(
            IngestionProperties properties, ModelGateway gateway, ModelGatewayProperties gatewayProperties) {
        return new Ingestion(
                new PdfPageExtractor(),
                new PageChunker(properties.chunkSize(), properties.chunkOverlap()),
                gateway,
                gatewayProperties.embeddingBatchSize(),
                properties.extractionLimits());
    }

    /** The library implements the port and depends on the queue, so the queue resolves the port at start. */
    @Bean
    IngestionQueue ingestionQueue(
            ObjectProvider<DocumentLifecycle> documents,
            Ingestion ingestion,
            UploadStore uploads,
            IngestionProperties properties) {
        return new IngestionQueue(
                documents::getObject, ingestion, uploads, properties.concurrency(), properties.extractionTimeout());
    }

    @Bean
    StartupRecovery startupRecovery(UploadStore uploads, DocumentLifecycle documents) {
        return new StartupRecovery(uploads, documents);
    }
}
