package dev.docassistant.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.docassistant.documents.Document;
import dev.docassistant.documents.UploadStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.stubbing.Answer;

/** The worker frame, ordering and watchdog of {@link IngestionQueue} with a fake lifecycle and ingestion. */
class IngestionQueueTest {

    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final IngestionResult READY = new IngestionResult.Ready(1, List.of());

    @TempDir
    Path dir;

    private final FakeDocumentLifecycle lifecycle = new FakeDocumentLifecycle();
    private final Ingestion ingestion = mock(Ingestion.class);
    private final List<UUID> runs = new CopyOnWriteArrayList<>();
    private final Map<UUID, Answer<IngestionResult>> behaviour = new ConcurrentHashMap<>();
    private UploadStore uploads;
    private IngestionQueue queue;

    @BeforeEach
    void setUp() {
        uploads = new UploadStore(dir);
        when(ingestion.process(any(), any(), any(), any(), any())).thenAnswer(invocation -> {
            UUID id = invocation.getArgument(0);
            runs.add(id);
            Answer<IngestionResult> answer = behaviour.get(id);
            return answer == null ? READY : answer.answer(invocation);
        });
    }

    @AfterEach
    void tearDown() {
        if (queue != null) {
            queue.stop();
        }
    }

    @Test
    void documentsRunOneAtATimeInArrivalOrderAndWaitingOnesKeepTheirOrder() throws Exception {
        start(Duration.ofSeconds(30));
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch firstRunning = new CountDownLatch(1);
        UUID first = upload();
        behaviour.put(first, invocation -> {
            firstRunning.countDown();
            release.await();
            return READY;
        });
        queue.enqueue(first);
        assertThat(firstRunning.await(10, TimeUnit.SECONDS)).isTrue();
        List<UUID> waiting = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            UUID id = upload();
            waiting.add(id);
            queue.enqueue(id);
        }

        assertThat(queue.status()).isEqualTo(new IngestionStatus(5, 1, 0, false));
        assertThat(lifecycle.claims).containsExactly(first);
        release.countDown();

        FakeDocumentLifecycle.await(() -> lifecycle.completed.size() == 6, WAIT, "six completions");
        List<UUID> expected = new ArrayList<>(List.of(first));
        expected.addAll(waiting);
        assertThat(runs).containsExactlyElementsOf(expected);
        assertThat(lifecycle.completed).containsExactlyElementsOf(expected);
        assertThat(IngestionQueue.class
                        .getDeclaredField("queue")
                        .getGenericType()
                        .getTypeName())
                .isEqualTo("java.util.concurrent.LinkedBlockingQueue<java.util.UUID>");
        FakeDocumentLifecycle.await(() -> queue.status().active() == 0, WAIT, "idle");
        assertThat(filesLeft()).isZero();
    }

    @Test
    void aDocumentThatCannotBeClaimedIsSkippedAndItsFileDeleted() {
        start(Duration.ofSeconds(30));
        UUID deleted = upload();
        lifecycle.notClaimable.add(deleted);
        UUID next = upload();

        queue.enqueue(deleted);
        queue.enqueue(next);

        FakeDocumentLifecycle.await(() -> lifecycle.completed.contains(next), WAIT, "next completion");
        assertThat(runs).containsExactly(next);
        assertThat(lifecycle.failed).doesNotContainKey(deleted);
        FakeDocumentLifecycle.await(() -> !Files.exists(uploads.pathFor(deleted)), WAIT, "file deletion");
    }

    @Test
    void aRuntimeExceptionFailsTheDocumentInterruptedAndTheWorkerCarriesOn() {
        start(Duration.ofSeconds(30));
        UUID broken = upload();
        behaviour.put(broken, invocation -> {
            throw new IllegalStateException("unexpected");
        });
        UUID next = upload();

        queue.enqueue(broken);
        queue.enqueue(next);

        FakeDocumentLifecycle.await(() -> lifecycle.completed.contains(next), WAIT, "next completion");
        assertThat(lifecycle.failed).containsEntry(broken, Document.FailureReason.INTERRUPTED);
        assertThat(uploads.pathFor(broken)).doesNotExist();
    }

    @Test
    void anOutOfMemoryErrorFailsTheDocumentInterruptedDeletesItsFileAndAReplacementWorkerCarriesOn() {
        start(Duration.ofSeconds(30));
        UUID exhausted = upload();
        behaviour.put(exhausted, invocation -> {
            throw new OutOfMemoryError("simulated");
        });
        UUID next = upload();

        queue.enqueue(exhausted);
        FakeDocumentLifecycle.await(() -> lifecycle.failed.containsKey(exhausted), WAIT, "interrupted status");
        queue.enqueue(next);

        FakeDocumentLifecycle.await(() -> lifecycle.completed.contains(next), WAIT, "replacement worker");
        assertThat(lifecycle.failed).containsEntry(exhausted, Document.FailureReason.INTERRUPTED);
        FakeDocumentLifecycle.await(() -> !Files.exists(uploads.pathFor(exhausted)), WAIT, "file deletion");
    }

    @Test
    void theWatchdogAbandonsARunThatIgnoresInterruptionAndTheNextDocumentWaitsForIt() {
        queue = new IngestionQueue(
                () -> lifecycle,
                ingestion,
                uploads,
                1,
                Duration.ofMillis(300),
                Duration.ofMillis(20),
                Duration.ofMillis(100));
        queue.start();
        CountDownLatch release = new CountDownLatch(1);
        UUID hung = upload();
        behaviour.put(hung, invocation -> {
            awaitIgnoringInterrupts(release);
            return READY;
        });
        UUID next = upload();

        queue.enqueue(hung);
        FakeDocumentLifecycle.await(() -> queue.status().abandoned() == 1, WAIT, "abandoned thread");
        // The abandoned count rises before the worker records the failure, so wait for the record too.
        FakeDocumentLifecycle.await(() -> lifecycle.failed.containsKey(hung), WAIT, "hung document marked failed");
        assertThat(lifecycle.failed).containsEntry(hung, Document.FailureReason.UNREADABLE_PDF);
        assertThat(lifecycle.completed).doesNotContain(hung);

        queue.enqueue(next);
        FakeDocumentLifecycle.await(() -> queue.status().stuck(), WAIT, "stuck flag");
        assertThat(lifecycle.claims).doesNotContain(next);
        assertThat(queue.status().active()).isEqualTo(1);

        release.countDown();
        FakeDocumentLifecycle.await(() -> lifecycle.completed.contains(next), WAIT, "next completion");
        assertThat(queue.status().abandoned()).isZero();
        assertThat(queue.status().stuck()).isFalse();
    }

    @Test
    void aStatusWriteThatFailsIsLoggedAndDoesNotKillTheWorker() {
        start(Duration.ofSeconds(30));
        UUID failing = upload();
        behaviour.put(failing, invocation -> new IngestionResult.Failed(IngestionResult.Reason.NO_EXTRACTABLE_TEXT));
        lifecycle.markFailedThrows = true;

        queue.enqueue(failing);
        FakeDocumentLifecycle.await(() -> runs.contains(failing), WAIT, "failing run");
        FakeDocumentLifecycle.await(() -> !Files.exists(uploads.pathFor(failing)), WAIT, "file deletion");
        lifecycle.markFailedThrows = false;
        UUID next = upload();
        queue.enqueue(next);

        FakeDocumentLifecycle.await(() -> lifecycle.completed.contains(next), WAIT, "next completion");
        assertThat(lifecycle.failed).doesNotContainKey(failing);
    }

    @Test
    void outcomesAreWrittenByKind() {
        start(Duration.ofSeconds(30));
        UUID failed = upload();
        UUID cancelled = upload();
        UUID raced = upload();
        behaviour.put(
                failed,
                invocation -> new IngestionResult.Failed(
                        IngestionResult.Reason.UNREADABLE_PDF, ExtractionLimitException.Limit.PAGES));
        behaviour.put(cancelled, invocation -> new IngestionResult.Cancelled(IngestionResult.Phase.EMBEDDING));
        behaviour.put(raced, invocation -> {
            lifecycle.completeReadyReturns = false;
            return READY;
        });

        queue.enqueue(failed);
        queue.enqueue(cancelled);
        queue.enqueue(raced);

        FakeDocumentLifecycle.await(() -> lifecycle.finished.contains(raced), WAIT, "raced completion");
        assertThat(lifecycle.failed).containsEntry(failed, Document.FailureReason.UNREADABLE_PDF);
        assertThat(lifecycle.failed).doesNotContainKeys(cancelled, raced);
        assertThat(lifecycle.completed).isEmpty();
    }

    @Test
    void aMissingFileIsACancellationWhenTheRowIsGoneAndInterruptedWhenItIsNot() {
        start(Duration.ofSeconds(30));
        UUID deleted = UUID.randomUUID();
        UUID orphaned = UUID.randomUUID();
        UUID marker = upload();
        lifecycle.deletedAfterClaim.add(deleted);

        queue.enqueue(deleted);
        queue.enqueue(orphaned);
        queue.enqueue(marker);
        FakeDocumentLifecycle.await(() -> lifecycle.completed.contains(marker), WAIT, "marker completion");

        assertThat(lifecycle.claims).containsExactly(deleted, orphaned, marker);
        assertThat(lifecycle.failed).doesNotContainKey(deleted);
        assertThat(lifecycle.failed).containsEntry(orphaned, Document.FailureReason.INTERRUPTED);
        verify(ingestion, never()).process(eq(deleted), any(), any(), any(), any());
        verify(ingestion, never()).process(eq(orphaned), any(), any(), any(), any());
    }

    @Test
    void aDocumentDeletedBetweenClaimAndFileNameIsCancelled() {
        start(Duration.ofSeconds(30));
        UUID deleted = upload();
        UUID marker = upload();
        lifecycle.deletedAfterClaim.add(deleted);

        queue.enqueue(deleted);
        queue.enqueue(marker);
        FakeDocumentLifecycle.await(() -> lifecycle.completed.contains(marker), WAIT, "marker completion");

        assertThat(lifecycle.failed).doesNotContainKey(deleted);
        assertThat(runs).containsExactly(marker);
        assertThat(uploads.pathFor(deleted)).doesNotExist();
    }

    @Test
    void stopInterruptsTheWorkersAndRestartIsANoOp() {
        start(Duration.ofSeconds(30));
        queue.start();

        assertThat(queue.isRunning()).isTrue();
        assertThat(queue.getPhase()).isGreaterThan(StartupRecovery.PHASE);
        queue.stop();
        assertThat(queue.isRunning()).isFalse();
    }

    private void start(Duration extractionTimeout) {
        queue = new IngestionQueue(() -> lifecycle, ingestion, uploads, 1, extractionTimeout);
        queue.start();
    }

    private UUID upload() {
        UUID id = UUID.randomUUID();
        try {
            Files.write(uploads.pathFor(id), "%PDF-1.7".getBytes(StandardCharsets.US_ASCII));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return id;
    }

    private long filesLeft() {
        try (var files = Files.list(dir)) {
            return files.filter(Files::isRegularFile).count();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Blocks on the latch and swallows interrupts, like a PDFBox call that never checks the flag. */
    private static void awaitIgnoringInterrupts(CountDownLatch latch) {
        while (latch.getCount() > 0) {
            try {
                latch.await();
            } catch (InterruptedException ignored) {
                // deliberately ignored: this is the run the watchdog must abandon
            }
        }
    }
}
