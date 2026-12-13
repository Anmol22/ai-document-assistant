package dev.docassistant.startup;

import dev.docassistant.gateway.ModelGateway;
import dev.docassistant.gateway.ModelGatewayProperties;
import dev.docassistant.index.KnowledgeIndex;
import dev.docassistant.ingestion.IngestionProperties;
import java.util.Set;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Startup safety checks that need both the model and the database (WF1 steps 5-6, BR5.4, BR5.5,
 * NFR12.5). It runs after Flyway, once the context is up and before requests are served; any mismatch
 * throws, which stops startup with a message naming both values. This class owns the wiring between
 * the gateway and the index, so neither depends on the other.
 */
@Component
class StartupChecks implements ApplicationRunner {

    static final String REEMBEDDING_NOTE =
            "Changing the embedding model requires re-embedding every document: see docs/adr/0001-pin-embedding-model.md";

    private static final Logger LOG = LoggerFactory.getLogger(StartupChecks.class);

    /** Logged once when two ingestion workers are configured (infrastructure-specification §1). */
    static final String CONCURRENCY_TWO_WARNING = "ingestion.concurrency=2 needs about 2.2 GB container memory";

    private final ModelGateway gateway;
    private final KnowledgeIndex index;
    private final ModelGatewayProperties properties;
    private final IngestionProperties ingestion;

    StartupChecks(
            ModelGateway gateway,
            KnowledgeIndex index,
            ModelGatewayProperties properties,
            IngestionProperties ingestion) {
        this.gateway = gateway;
        this.index = index;
        this.properties = properties;
        this.ingestion = ingestion;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (ingestion.concurrency() >= 2) {
            LOG.warn(CONCURRENCY_TWO_WARNING);
        }
        LOG.info(
                "config chatModel={} embeddingModel={} embeddingDimension={} allowedHosts={}",
                properties.chatModel(),
                properties.embeddingModel(),
                properties.embeddingDimension(),
                properties.allowedHosts());

        int columnDimension = index.columnDimension();
        if (properties.embeddingDimension() != columnDimension) {
            throw new IllegalStateException("Configured gateway.embedding-dimension is "
                    + properties.embeddingDimension() + " but the chunks.embedding column is vector(" + columnDimension
                    + "). " + REEMBEDDING_NOTE);
        }

        int probeDimension = gateway.probeEmbeddingDimension();
        if (probeDimension != columnDimension) {
            throw new IllegalStateException("The embedding model '" + gateway.embeddingModelName() + "' returns "
                    + probeDimension + " dimensions but the chunks.embedding column is vector(" + columnDimension
                    + "). " + REEMBEDDING_NOTE);
        }

        Set<String> stored = index.storedEmbeddingModels();
        Set<String> others = new TreeSet<>(stored);
        others.remove(gateway.embeddingModelName());
        if (!others.isEmpty()) {
            throw new IllegalStateException("The configured embedding model is '" + gateway.embeddingModelName()
                    + "' but stored chunks were embedded with " + others + ". " + REEMBEDDING_NOTE);
        }
        LOG.info("startup.checks.passed embeddingDimension={} storedModels={}", columnDimension, stored.size());
    }
}
