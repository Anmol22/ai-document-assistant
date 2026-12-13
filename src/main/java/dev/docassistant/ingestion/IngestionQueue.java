package dev.docassistant.ingestion;

import dev.docassistant.documents.Document;
import dev.docassistant.documents.UploadMissingException;
import dev.docassistant.documents.UploadStore;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * The ingestion queue and its workers (BR13.2, BR13.3, BR13.8, BR15.3; reliability-design §1, §3).
 *
 * <ul>
 *   <li>An unbounded first-in-first-out queue of document IDs only; the bytes wait on disk ({@link UploadStore})
 *       (NFR6.7). {@code concurrency} platform threads {@code ingest-<n>} take from it.
 *   <li>Every run ends {@code ready} or {@code failed}: any error becomes {@code failed(INTERRUPTED)}, an {@link
 *       Error} after the status write. The temporary file is deleted on every path (NFR5.5).
 *   <li>Each worker runs ingestion on its own single-thread daemon executor {@code pdf-extract-<n>} under a
 *       watchdog. The watchdog fires when the run has given no progress signal (a page or an embedding batch
 *       asking whether the document is still wanted) for {@code extraction-timeout}: a parse or page that never
 *       returns. The document then fails {@code UNREADABLE_PDF} with {@code limit=time}. A thread that has not
 *       stopped 5 s after its interrupt is abandoned and replaced. A worker keeps at most one abandoned thread
 *       and does not start the next document while it is alive (infrastructure-specification §1).
 *   <li>Started after {@link StartupRecovery} (lifecycle phase {@link #PHASE}).
 * </ul>
 */
public class IngestionQueue implements SmartLifecycle {

    public static final int PHASE = StartupRecovery.PHASE + 100;

    static final Duration DEFAULT_RECHECK = Duration.ofSeconds(1);
    static final Duration DEFAULT_ABANDON_GRACE = Duration.ofSeconds(5);

    private static final Logger LOG = LoggerFactory.getLogger(IngestionQueue.class);

    private final LinkedBlockingQueue<UUID> queue = new LinkedBlockingQueue<>();
    private final Map<UUID, Long> enqueuedAt = new ConcurrentHashMap<>();
    /** Enqueued documents whose run has not finished: queued plus running. */
    private final AtomicInteger outstanding = new AtomicInteger();

    private final List<Worker> workers = new CopyOnWriteArrayList<>();
    private final Supplier<DocumentLifecycle> lifecycleSource;
    private final Ingestion ingestion;
    private final UploadStore uploads;
    private final int concurrency;
    private final Duration extractionTimeout;
    private final Duration recheck;
    private final Duration abandonGrace;

    private volatile DocumentLifecycle lifecycle;
    private volatile boolean running;

    public IngestionQueue(
            Supplier<DocumentLifecycle> lifecycle,
            Ingestion ingestion,
            UploadStore uploads,
            int concurrency,
            Duration extractionTimeout) {
        this(lifecycle, ingestion, uploads, concurrency, extractionTimeout, DEFAULT_RECHECK, DEFAULT_ABANDON_GRACE);
    }

    IngestionQueue(
            Supplier<DocumentLifecycle> lifecycle,
            Ingestion ingestion,
            UploadStore uploads,
            int concurrency,
            Duration extractionTimeout,
            Duration recheck,
            Duration abandonGrace) {
        if (concurrency < 1) {
            throw new IllegalArgumentException("concurrency must be >= 1");
        }
        this.lifecycleSource = Objects.requireNonNull(lifecycle, "lifecycle");
        this.ingestion = Objects.requireNonNull(ingestion, "ingestion");
        this.uploads = Objects.requireNonNull(uploads, "uploads");
        this.concurrency = concurrency;
        this.extractionTimeout = positive(extractionTimeout, "extractionTimeout");
        this.recheck = positive(recheck, "recheck");
        this.abandonGrace = positive(abandonGrace, "abandonGrace");
    }

    /** Queues a document whose file is already in the upload store (BR13.1, BR13.3). */
    public void enqueue(UUID documentId) {
        Objects.requireNonNull(documentId, "documentId");
        enqueuedAt.put(documentId, System.nanoTime());
        outstanding.incrementAndGet();
        queue.add(documentId);
    }

    /**
     * A snapshot for the health check (contract C3 addition for u4). {@code active} counts documents taken from
     * the queue whose run has not finished, so a document is never invisible between the two.
     */
    public IngestionStatus status() {
        int taken = outstanding.get();
        int queued = queue.size();
        int active = Math.max(0, taken - queued);
        int abandoned = 0;
        boolean stuck = false;
        for (Worker worker : workers) {
            Thread thread = worker.abandoned;
            if (thread != null && thread.isAlive()) {
                abandoned++;
                stuck |= worker.stuck;
            }
        }
        return new IngestionStatus(queued, active, abandoned, stuck);
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        lifecycle = Objects.requireNonNull(lifecycleSource.get(), "lifecycle");
        running = true;
        for (int n = 1; n <= concurrency; n++) {
            Worker worker = new Worker(n);
            workers.add(worker);
            worker.startThread();
        }
        LOG.info("ingestion.queue.started concurrency={}", concurrency);
    }

    /** Interrupts the workers; queued IDs stay {@code pending} and startup recovery fails them (BR14.1). */
    @Override
    public synchronized void stop() {
        running = false;
        for (Worker worker : workers) {
            worker.shutdown();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return PHASE;
    }

    private static Duration positive(Duration value, String name) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(name + " must be > 0");
        }
        return value;
    }

    private static long elapsedMs(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }

    /** One worker thread, its extraction executor and its abandoned-thread slot. */
    private final class Worker implements Runnable {

        private final int number;
        private volatile Thread thread;
        private volatile ExecutorService extraction;
        private volatile Thread extractionThread;
        private volatile Thread abandoned;
        private volatile long abandonedAtNanos;
        private volatile boolean stuck;

        Worker(int number) {
            this.number = number;
        }

        void startThread() {
            Thread started = new Thread(this, "ingest-" + number);
            started.setDaemon(true);
            thread = started;
            started.start();
        }

        void shutdown() {
            Thread current = thread;
            if (current != null) {
                current.interrupt();
            }
            ExecutorService executor = extraction;
            if (executor != null) {
                executor.shutdownNow();
            }
        }

        @Override
        public void run() {
            while (running) {
                UUID id;
                try {
                    id = queue.take();
                } catch (InterruptedException stopped) {
                    return;
                }
                try {
                    processOne(id);
                } catch (Error error) {
                    LOG.error(
                            "ingestion.worker.error error={}", error.getClass().getSimpleName());
                    if (running) {
                        startThread(); // keeps the pool at its configured size
                    }
                    throw error;
                } finally {
                    outstanding.decrementAndGet();
                }
                if (Thread.interrupted() && !running) {
                    return;
                }
            }
        }

        /** The outer frame (reliability-design §1): every run ends, and the file always goes. */
        private void processOne(UUID id) {
            long started = System.nanoTime();
            DocumentLifecycle documents = lifecycle;
            try {
                awaitAbandonedExtraction(id);
                if (!documents.claim(id)) {
                    LOG.info("ingestion.skipped documentId={} status=not_pending", id);
                    return;
                }
                Long queuedAt = enqueuedAt.remove(id);
                LOG.info(
                        "ingestion.started documentId={} queueWaitMs={}",
                        id,
                        queuedAt == null ? 0 : elapsedMs(queuedAt));
                finish(documents, id, runIngestion(documents, id), started);
            } catch (Throwable t) {
                if (t instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                LOG.error(
                        "ingestion.error documentId={} error={}",
                        id,
                        t.getClass().getSimpleName());
                failInterrupted(documents, id);
                if (t instanceof Error error) {
                    throw error;
                }
            } finally {
                enqueuedAt.remove(id);
                uploads.delete(id);
            }
        }

        private IngestionResult runIngestion(DocumentLifecycle documents, UUID id) throws InterruptedException {
            Path pdf;
            try {
                pdf = uploads.open(id);
            } catch (UploadMissingException missing) {
                if (!documents.stillProcessing(id)) {
                    return new IngestionResult.Cancelled(IngestionResult.Phase.EXTRACTING);
                }
                throw missing; // the row exists but its file does not: INTERRUPTED (BR13.8)
            }
            Optional<String> fileName = documents.fileName(id);
            if (fileName.isEmpty()) {
                return new IngestionResult.Cancelled(IngestionResult.Phase.EXTRACTING);
            }
            AtomicLong lastProgress = new AtomicLong(System.nanoTime());
            BooleanSupplier stillWanted = () -> {
                lastProgress.set(System.nanoTime());
                return documents.stillProcessing(id);
            };
            Instant deadline = Instant.now().plus(extractionTimeout);
            CountDownLatch ended = new CountDownLatch(1);
            AtomicBoolean began = new AtomicBoolean();
            Future<IngestionResult> future = extraction().submit(() -> {
                began.set(true);
                try {
                    return ingestion.process(id, pdf, fileName.get(), stillWanted, deadline);
                } finally {
                    ended.countDown();
                }
            });
            return await(id, future, ended, began, lastProgress);
        }

        private IngestionResult await(
                UUID id,
                Future<IngestionResult> future,
                CountDownLatch ended,
                AtomicBoolean began,
                AtomicLong lastProgress)
                throws InterruptedException {
            long pollMs = Math.max(1, Math.min(recheck.toMillis(), extractionTimeout.toMillis()));
            while (true) {
                try {
                    return future.get(pollMs, TimeUnit.MILLISECONDS);
                } catch (TimeoutException notYet) {
                    if (System.nanoTime() - lastProgress.get() >= extractionTimeout.toNanos()) {
                        return timedOut(id, future, ended, began);
                    }
                } catch (InterruptedException stopping) {
                    future.cancel(true);
                    throw stopping;
                } catch (ExecutionException failed) {
                    Throwable cause = failed.getCause();
                    if (cause instanceof RuntimeException runtime) {
                        throw runtime;
                    }
                    if (cause instanceof Error error) {
                        throw error;
                    }
                    throw new IllegalStateException("Ingestion run failed", cause);
                }
            }
        }

        /** The watchdog fired: interrupt, wait the grace period, abandon the thread if it is still busy. */
        private IngestionResult timedOut(
                UUID id, Future<IngestionResult> future, CountDownLatch ended, AtomicBoolean began)
                throws InterruptedException {
            future.cancel(true);
            boolean stopped = !began.get() || ended.await(abandonGrace.toMillis(), TimeUnit.MILLISECONDS);
            if (!stopped) {
                abandoned = extractionThread;
                abandonedAtNanos = System.nanoTime();
                stuck = false;
                ExecutorService old = extraction;
                extraction = null;
                old.shutdownNow();
                LOG.warn("ingestion.extraction.abandoned documentId={}", id);
            }
            return new IngestionResult.Failed(
                    IngestionResult.Reason.UNREADABLE_PDF, ExtractionLimitException.Limit.TIME);
        }

        /**
         * While this worker's abandoned extraction thread is alive, the next document waits (it is still {@code
         * pending}). After a further {@code extraction-timeout} the worker logs {@code ingestion.extraction.stuck}
         * once and reports itself stuck until the thread exits.
         */
        private void awaitAbandonedExtraction(UUID waiting) throws InterruptedException {
            Thread previous = abandoned;
            if (previous == null) {
                return;
            }
            while (previous.isAlive()) {
                if (!stuck && System.nanoTime() - abandonedAtNanos >= extractionTimeout.toNanos()) {
                    stuck = true;
                    LOG.warn("ingestion.extraction.stuck documentId={}", waiting);
                }
                previous.join(Math.max(1, recheck.toMillis()));
            }
            abandoned = null;
            stuck = false;
        }

        private ExecutorService extraction() {
            if (extraction == null) {
                extraction = Executors.newSingleThreadExecutor(task -> {
                    Thread created = new Thread(task, "pdf-extract-" + number);
                    created.setDaemon(true);
                    extractionThread = created;
                    return created;
                });
            }
            return extraction;
        }

        private void finish(DocumentLifecycle documents, UUID id, IngestionResult result, long started) {
            switch (result) {
                case IngestionResult.Ready ready -> {
                    if (documents.completeReady(id, ready.pageCount(), ready.chunks())) {
                        LOG.info(
                                "ingestion.completed documentId={} chunks={} pages={} durationMs={}",
                                id,
                                ready.chunks().size(),
                                ready.pageCount(),
                                elapsedMs(started));
                    } else {
                        LOG.info("ingestion.cancelled documentId={} phase=ready", id);
                    }
                }
                case IngestionResult.Failed failed -> {
                    documents.markFailed(
                            id, Document.FailureReason.valueOf(failed.reason().name()));
                    LOG.warn(
                            "ingestion.failed documentId={} reason={} limit={}",
                            id,
                            failed.reason(),
                            failed.limit() == null ? "-" : failed.limit().logValue());
                }
                case IngestionResult.Cancelled cancelled ->
                    LOG.info(
                            "ingestion.cancelled documentId={} phase={}",
                            id,
                            cancelled.phase().logValue());
            }
        }

        /** The catch-all status write (BR13.8). If it fails too, startup recovery fails the document later. */
        private void failInterrupted(DocumentLifecycle documents, UUID id) {
            try {
                documents.markFailed(id, Document.FailureReason.INTERRUPTED);
                LOG.warn("ingestion.failed documentId={} reason={} limit=-", id, Document.FailureReason.INTERRUPTED);
            } catch (RuntimeException writeFailed) {
                LOG.error(
                        "ingestion.status_write_failed documentId={} error={}",
                        id,
                        writeFailed.getClass().getSimpleName());
            }
        }
    }
}
