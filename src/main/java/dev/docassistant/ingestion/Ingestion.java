package dev.docassistant.ingestion;

import dev.docassistant.gateway.ModelGateway;
import dev.docassistant.gateway.ModelUnavailableException;
import dev.docassistant.gateway.RetryProfile;
import dev.docassistant.index.ChunkToStore;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The stateless ingestion pipeline (WF-I steps 2-4): extract pages within the limits, chunk each page, embed
 * the chunks in batches. It writes nothing; the worker stores the result.
 *
 * <p>It batches embeddings itself ({@code gateway.embedding-batch-size} texts per gateway call, with the
 * {@link RetryProfile#INGESTION} profile) and asks {@code stillWanted} before every batch, so a document deleted
 * while processing stops at its next batch (BR15.4). Logs carry IDs and counts only.
 */
public class Ingestion {

    private static final Logger LOG = LoggerFactory.getLogger(Ingestion.class);

    private final PdfPageExtractor extractor;
    private final PageChunker chunker;
    private final ModelGateway gateway;
    private final int embeddingBatchSize;
    private final ExtractionLimits limits;

    public Ingestion(
            PdfPageExtractor extractor,
            PageChunker chunker,
            ModelGateway gateway,
            int embeddingBatchSize,
            ExtractionLimits limits) {
        if (embeddingBatchSize < 1) {
            throw new IllegalArgumentException("embeddingBatchSize must be >= 1");
        }
        this.extractor = Objects.requireNonNull(extractor, "extractor");
        this.chunker = Objects.requireNonNull(chunker, "chunker");
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.embeddingBatchSize = embeddingBatchSize;
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    /**
     * Processes one PDF.
     *
     * @param documentId for logs only
     * @param pdf the document's temporary file
     * @param fileName stored on every chunk as metadata
     * @param stillWanted asked before every page and every embedding batch
     * @param deadline extraction must finish before it
     * @return {@code Ready}, {@code Failed} or {@code Cancelled}; a model failure is {@code
     *     Failed(EMBEDDING_UNAVAILABLE)}
     * @throws IllegalStateException when the model returns a different number of vectors than texts
     */
    public IngestionResult process(
            UUID documentId, Path pdf, String fileName, BooleanSupplier stillWanted, Instant deadline) {
        PdfPageExtractor.Extraction extraction;
        try {
            extraction = extractor.extract(pdf, limits, stillWanted, deadline);
        } catch (PdfPageExtractor.UnreadablePdfException e) {
            return new IngestionResult.Failed(IngestionResult.Reason.UNREADABLE_PDF);
        } catch (ExtractionLimitException e) {
            return new IngestionResult.Failed(IngestionResult.Reason.UNREADABLE_PDF, e.limit());
        } catch (ExtractionCancelledException e) {
            return new IngestionResult.Cancelled(IngestionResult.Phase.EXTRACTING);
        }
        LOG.info(
                "ingestion.extracted documentId={} pages={} pagesWithText={}",
                documentId,
                extraction.pageCount(),
                extraction.pages().size());

        PageChunker.Chunking chunking = chunker.chunkCounting(extraction.pages());
        List<ChunkDraft> drafts = chunking.chunks();
        // BR2.4: empty candidates are dropped; only the id and the counts are logged, never text.
        LOG.info(
                "ingestion.chunked documentId={} chunks={} droppedEmptyChunks={}",
                documentId,
                drafts.size(),
                chunking.droppedEmpty());
        if (drafts.isEmpty()) {
            return new IngestionResult.Failed(IngestionResult.Reason.NO_EXTRACTABLE_TEXT);
        }

        List<float[]> vectors = new ArrayList<>(drafts.size());
        for (int from = 0; from < drafts.size(); from += embeddingBatchSize) {
            if (!stillWanted.getAsBoolean()) {
                return new IngestionResult.Cancelled(IngestionResult.Phase.EMBEDDING);
            }
            List<String> batch = drafts.subList(from, Math.min(from + embeddingBatchSize, drafts.size())).stream()
                    .map(ChunkDraft::text)
                    .toList();
            List<float[]> batchVectors;
            try {
                batchVectors = gateway.embed(batch, RetryProfile.INGESTION);
            } catch (ModelUnavailableException e) {
                return new IngestionResult.Failed(IngestionResult.Reason.EMBEDDING_UNAVAILABLE);
            }
            if (batchVectors == null || batchVectors.size() != batch.size()) {
                throw new IllegalStateException("Embedding returned "
                        + (batchVectors == null ? 0 : batchVectors.size()) + " vectors for " + batch.size()
                        + " chunks");
            }
            vectors.addAll(batchVectors);
        }

        String model = gateway.embeddingModelName();
        List<ChunkToStore> chunks = new ArrayList<>(drafts.size());
        for (int i = 0; i < drafts.size(); i++) {
            ChunkDraft draft = drafts.get(i);
            chunks.add(new ChunkToStore(
                    fileName, draft.pageNumber(), draft.chunkIndex(), draft.text(), vectors.get(i), model));
        }
        LOG.info("ingestion.embedded documentId={} chunks={}", documentId, chunks.size());
        return new IngestionResult.Ready(extraction.pageCount(), chunks);
    }
}
