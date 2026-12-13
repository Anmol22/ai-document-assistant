package dev.docassistant.documents;

import dev.docassistant.index.ChunkToStore;
import dev.docassistant.index.KnowledgeIndex;
import dev.docassistant.ingestion.DocumentLifecycle;
import dev.docassistant.ingestion.IngestionProperties;
import dev.docassistant.ingestion.IngestionQueue;
import dev.docassistant.ingestion.PdfSignature;
import dev.docassistant.operations.ErrorCode;
import java.io.IOException;
import java.io.InputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MultipartFile;

/**
 * Owns documents and their lifecycle (WF-U, WF-I status writes, WF-S, WF-L).
 *
 * <ul>
 *   <li>{@link #accept} runs the upload checks in order and writes nothing until every check has passed, so a
 *       rejection leaves nothing behind (BR11.4). An accepted upload is a {@code pending} row plus its temporary
 *       file, and its ID goes on the {@link IngestionQueue}.
 *   <li>It implements the {@link DocumentLifecycle} port the queue and startup recovery use.
 *   <li>The ready transaction and the delete both lock the row, so a ready document without its chunks never
 *       exists (NFR5.7).
 * </ul>
 *
 * Logs carry IDs, sizes, codes, counts and durations only; never the file name or content (BR15.5).
 */
@Service
public class DocumentLibrary implements DocumentLifecycle {

    /** Used when a multipart part carries no file name. */
    static final String UNNAMED = "unnamed.pdf";

    private static final Logger LOG = LoggerFactory.getLogger(DocumentLibrary.class);
    private static final int DIGEST_BUFFER = 64 * 1024;

    private final DocumentRepository repository;
    private final KnowledgeIndex knowledgeIndex;
    private final UploadStore uploads;
    private final IngestionQueue queue;
    private final TransactionTemplate transactions;
    private final DataSize maxUploadSize;

    DocumentLibrary(
            DocumentRepository repository,
            KnowledgeIndex knowledgeIndex,
            UploadStore uploads,
            IngestionQueue queue,
            TransactionTemplate transactions,
            IngestionProperties properties) {
        this.repository = repository;
        this.knowledgeIndex = knowledgeIndex;
        this.uploads = uploads;
        this.queue = queue;
        this.transactions = transactions;
        this.maxUploadSize = properties.maxUploadSize();
    }

    /**
     * Accepts an upload (WF-U): presence, size, signature, hash, duplicate check, insert, move to the temporary
     * file, enqueue.
     *
     * @throws UploadRejectedException for a missing, empty, oversize or non-PDF upload
     * @throws DuplicateDocumentException when an active document has the same content
     * @throws UploadStorageException when the upload cannot be read or stored
     */
    public Document accept(MultipartFile file) {
        long started = System.nanoTime();
        if (file == null) {
            throw rejected(ErrorCode.MISSING_FILE, -1);
        }
        long size = file.getSize();
        if (size <= 0) {
            throw rejected(ErrorCode.EMPTY_UPLOAD, 0);
        }
        if (size > maxUploadSize.toBytes()) {
            LOG.info("document.rejected code={} sizeBytes={}", ErrorCode.FILE_TOO_LARGE, size);
            throw UploadRejectedException.tooLarge(maxUploadSize);
        }
        if (!hasPdfSignature(file)) {
            throw rejected(ErrorCode.UNSUPPORTED_MEDIA_TYPE, size);
        }
        String hash = sha256(file);
        Optional<UUID> existing = repository.findActiveByHash(hash);
        if (existing.isPresent()) {
            throw duplicate(existing.get(), size);
        }
        Document document = insertPending(file, hash, size);
        try {
            uploads.moveIn(file, document.id());
        } catch (UploadStorageException e) {
            repository.delete(document.id());
            throw e;
        }
        queue.enqueue(document.id());
        LOG.info("document.accepted documentId={} sizeBytes={} durationMs={}", document.id(), size, elapsedMs(started));
        return document;
    }

    /** Inserts the pending row; the partial unique index decides a concurrent duplicate (BR12.3, NFR7.9). */
    private Document insertPending(MultipartFile file, String hash, long size) {
        Instant now = Instant.now();
        String fileName =
                file.getOriginalFilename() == null || file.getOriginalFilename().isBlank()
                        ? UNNAMED
                        : file.getOriginalFilename();
        Document document = new Document(
                UUID.randomUUID(), fileName, hash, size, Document.Status.PENDING, null, null, null, now, now);
        try {
            repository.insert(document);
            return document;
        } catch (DuplicateKeyException e) {
            if (!isActiveHashViolation(e)) {
                throw e;
            }
            UUID winner = repository
                    .findActiveByHash(hash)
                    // The winner already failed or was deleted: the hash is free again, so insert once more.
                    .orElse(null);
            if (winner == null) {
                repository.insert(document);
                return document;
            }
            throw duplicate(winner, size);
        }
    }

    private static boolean isActiveHashViolation(DuplicateKeyException e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t.getMessage() != null && t.getMessage().contains(DocumentRepository.ACTIVE_HASH_INDEX)) {
                return true;
            }
        }
        return false;
    }

    /** The document with this identifier (BR1.5). */
    public Document get(UUID id) {
        return repository.findById(id).orElseThrow(() -> new DocumentNotFoundException(id));
    }

    /** Every document, newest first, ties broken by ID (BR15.1). */
    public List<Document> list() {
        return repository.findAllNewestFirst();
    }

    /**
     * Deletes a document in any state (BR15.2-BR15.4). In one transaction the row is locked and deleted, and its
     * chunks go with it; then its temporary file, if any, is deleted.
     *
     * @throws DocumentNotFoundException when no document has this ID
     */
    public void delete(UUID id) {
        long[] outcome = new long[2];
        Document.Status statusAtDeletion = transactions.execute(status -> {
            Document.Status current = repository.lockStatus(id).orElseThrow(() -> new DocumentNotFoundException(id));
            outcome[0] = repository.countChunks(id);
            repository.delete(id);
            return current;
        });
        uploads.delete(id);
        LOG.info(
                "document.deleted documentId={} statusAtDeletion={} chunksRemoved={}",
                id,
                statusAtDeletion == null ? "-" : statusAtDeletion.value(),
                outcome[0]);
    }

    /** The given IDs that name an existing document, in any state (contract C3; u2 BR7.1). */
    public Set<UUID> existingIds(Set<UUID> ids) {
        return Set.copyOf(repository.existingIds(Set.copyOf(ids)));
    }

    /** The given IDs whose document is {@code ready}; others are skipped silently (u2 BR7.2). */
    public Set<UUID> readyIds(Set<UUID> ids) {
        return Set.copyOf(repository.readyIds(Set.copyOf(ids)));
    }

    /** Every {@code ready} document's ID, for a whole-library question (u2 BR7.2, BR7.3). */
    public Set<UUID> allReadyIds() {
        return Set.copyOf(repository.allReadyIds());
    }

    // --- DocumentLifecycle (the ingestion worker and startup recovery) ---------------------------------------

    @Override
    public boolean claim(UUID id) {
        return repository.transition(id, Document.Status.PENDING, Document.Status.PROCESSING, Instant.now());
    }

    @Override
    public boolean stillProcessing(UUID id) {
        return repository.findStatus(id).map(Document.Status.PROCESSING::equals).orElse(false);
    }

    /**
     * Stores every chunk and switches to {@code ready} in one transaction. The row is locked first and must still
     * be {@code processing}; otherwise nothing is stored and this returns false (BR3.1, BR15.4, NFR5.7).
     */
    @Override
    public boolean completeReady(UUID id, int pageCount, List<ChunkToStore> chunks) {
        if (pageCount < 1) {
            throw new IllegalArgumentException("pageCount must be >= 1");
        }
        Boolean stored = transactions.execute(status -> {
            Optional<Document.Status> current = repository.lockStatus(id);
            if (current.isEmpty() || current.get() != Document.Status.PROCESSING) {
                return false;
            }
            knowledgeIndex.storeAll(id, chunks);
            repository.markReady(id, pageCount, chunks.size(), Instant.now());
            return true;
        });
        return Boolean.TRUE.equals(stored);
    }

    /** Fails a pending or processing document with a typed reason; any other state is left as is (BR1.3). */
    @Override
    public boolean markFailed(UUID id, Document.FailureReason reason) {
        boolean written = repository.markFailed(id, reason, Instant.now());
        if (!written) {
            LOG.warn("document.transition.refused documentId={} to=failed reason={}", id, reason);
        }
        return written;
    }

    @Override
    public Optional<String> fileName(UUID id) {
        return repository.findFileName(id);
    }

    @Override
    public List<UUID> failAllUnfinished() {
        List<UUID> failed = transactions.execute(status -> {
            List<UUID> ids = repository.failAllUnfinished(Instant.now());
            for (UUID id : ids) {
                knowledgeIndex.removeAll(id);
            }
            return ids;
        });
        return failed == null ? List.of() : List.copyOf(failed);
    }

    // --- helpers ---------------------------------------------------------------------------------------------

    private static UploadRejectedException rejected(ErrorCode code, long size) {
        LOG.info("document.rejected code={} sizeBytes={}", code, size < 0 ? "-" : String.valueOf(size));
        return UploadRejectedException.of(code);
    }

    private static DuplicateDocumentException duplicate(UUID existing, long size) {
        LOG.info(
                "document.rejected code={} sizeBytes={} existingDocumentId={}",
                ErrorCode.DUPLICATE_DOCUMENT,
                size,
                existing);
        return new DuplicateDocumentException(existing);
    }

    private static boolean hasPdfSignature(MultipartFile file) {
        try (InputStream in = file.getInputStream()) {
            return PdfSignature.matches(in);
        } catch (IOException e) {
            LOG.error(
                    "document.read.failed step=signature error={}", e.getClass().getSimpleName());
            throw new UploadStorageException(e);
        }
    }

    /** SHA-256 of the upload, streamed once (performance-design §1). */
    private static String sha256(MultipartFile file) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
        try (InputStream in = new DigestInputStream(file.getInputStream(), digest)) {
            byte[] buffer = new byte[DIGEST_BUFFER];
            while (in.read(buffer) != -1) {
                // reading feeds the digest
            }
        } catch (IOException e) {
            LOG.error("document.read.failed step=hash error={}", e.getClass().getSimpleName());
            throw new UploadStorageException(e);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static long elapsedMs(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }
}
