package dev.docassistant.ingestion;

import dev.docassistant.documents.Document;
import dev.docassistant.index.ChunkToStore;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

/** An in-memory {@link DocumentLifecycle} that records every call, for the queue and recovery tests. */
class FakeDocumentLifecycle implements DocumentLifecycle {

    final List<UUID> claims = new CopyOnWriteArrayList<>();
    final List<UUID> completed = new CopyOnWriteArrayList<>();
    final Map<UUID, Document.FailureReason> failed = new ConcurrentHashMap<>();
    final List<UUID> finished = new CopyOnWriteArrayList<>();
    final Set<UUID> notClaimable = ConcurrentHashMap.newKeySet();
    final Set<UUID> gone = ConcurrentHashMap.newKeySet();
    /** Claimed normally, then deleted: no longer processing and without a file name. */
    final Set<UUID> deletedAfterClaim = ConcurrentHashMap.newKeySet();

    volatile boolean markFailedThrows;
    volatile boolean completeReadyReturns = true;
    volatile List<UUID> unfinished = List.of();

    @Override
    public boolean claim(UUID id) {
        claims.add(id);
        return !notClaimable.contains(id) && !gone.contains(id);
    }

    @Override
    public boolean stillProcessing(UUID id) {
        return !gone.contains(id) && !deletedAfterClaim.contains(id);
    }

    @Override
    public boolean completeReady(UUID id, int pageCount, List<ChunkToStore> chunks) {
        if (completeReadyReturns) {
            completed.add(id);
        }
        finished.add(id);
        return completeReadyReturns;
    }

    @Override
    public boolean markFailed(UUID id, Document.FailureReason reason) {
        if (markFailedThrows) {
            throw new IllegalStateException("database down");
        }
        failed.put(id, reason);
        finished.add(id);
        return true;
    }

    @Override
    public Optional<String> fileName(UUID id) {
        return gone.contains(id) || deletedAfterClaim.contains(id)
                ? Optional.empty()
                : Optional.of("SENTINEL-FILENAME-7f3a.pdf");
    }

    @Override
    public List<UUID> failAllUnfinished() {
        List<UUID> ids = new ArrayList<>(unfinished);
        ids.forEach(id -> failed.put(id, Document.FailureReason.INTERRUPTED));
        return ids;
    }

    /** Polls the condition every 10 ms until it holds or the timeout passes; fails the test on timeout. */
    static void await(BooleanSupplier condition, Duration timeout, String what) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Timed out waiting for " + what);
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted waiting for " + what, e);
            }
        }
    }
}
