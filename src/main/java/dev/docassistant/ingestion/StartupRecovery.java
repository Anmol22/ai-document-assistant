package dev.docassistant.ingestion;

import dev.docassistant.documents.UploadStore;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Startup recovery (WF-S; BR14.1, BR14.2; reliability-design §4). Its lifecycle phase is far below the web
 * server's and {@link IngestionQueue}'s, so it finishes before requests are served and before any worker runs:
 *
 * <ol>
 *   <li>create the upload directory and the multipart spool;
 *   <li>in one transaction, remove the chunks of every {@code pending} or {@code processing} document and fail it
 *       {@code INTERRUPTED}, so its hash is free again (BR12.2);
 *   <li>delete every leftover file under the upload directory, the spool included;
 *   <li>log {@code recovery.interrupted} and {@code recovery.temp_swept}.
 * </ol>
 *
 * A database failure in step 2 fails startup. A file that cannot be deleted is counted, not fatal.
 */
public class StartupRecovery implements SmartLifecycle {

    public static final int PHASE = Integer.MIN_VALUE + 100;

    private static final Logger LOG = LoggerFactory.getLogger(StartupRecovery.class);

    private final UploadStore uploads;
    private final DocumentLifecycle documents;
    private volatile boolean running;

    public StartupRecovery(UploadStore uploads, DocumentLifecycle documents) {
        this.uploads = Objects.requireNonNull(uploads, "uploads");
        this.documents = Objects.requireNonNull(documents, "documents");
    }

    /** Runs the recovery once; public so tests can run it against seeded data. */
    public void recover() {
        uploads.ensureDirectories();
        List<UUID> interrupted = documents.failAllUnfinished();
        if (interrupted.isEmpty()) {
            LOG.info("recovery.interrupted count=0 documentIds=[]");
        } else {
            LOG.warn("recovery.interrupted count={} documentIds={}", interrupted.size(), interrupted);
        }
        UploadStore.SweepResult swept = uploads.sweep();
        LOG.info("recovery.temp_swept count={} failed={}", swept.deleted(), swept.failed());
    }

    @Override
    public void start() {
        recover();
        running = true;
    }

    @Override
    public void stop() {
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return PHASE;
    }
}
