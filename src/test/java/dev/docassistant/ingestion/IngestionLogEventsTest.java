package dev.docassistant.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.docassistant.documents.UploadStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Every ingestion and recovery event of observability-design §1 with its fields. The fake lifecycle names every
 * file {@code SENTINEL-FILENAME-7f3a.pdf}; it never appears in a line.
 */
@ExtendWith(OutputCaptureExtension.class)
class IngestionLogEventsTest {

    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final String FILE_SENTINEL = "SENTINEL-FILENAME-7f3a.pdf";

    @TempDir
    Path dir;

    private final FakeDocumentLifecycle lifecycle = new FakeDocumentLifecycle();
    private final Ingestion ingestion = mock(Ingestion.class);
    private final Map<UUID, IngestionResult> results = new ConcurrentHashMap<>();
    private final CountDownLatch release = new CountDownLatch(1);
    private UploadStore uploads;
    private IngestionQueue queue;

    @BeforeEach
    void setUp() {
        uploads = new UploadStore(dir);
        when(ingestion.process(any(), any(), any(), any(), any())).thenAnswer(invocation -> {
            IngestionResult result = results.get(invocation.<UUID>getArgument(0));
            if (result == null) {
                while (release.getCount() > 0) {
                    try {
                        release.await();
                    } catch (InterruptedException ignored) {
                        // a run the watchdog must abandon
                    }
                }
                return new IngestionResult.Ready(1, List.of());
            }
            return result;
        });
        queue = new IngestionQueue(
                () -> lifecycle,
                ingestion,
                uploads,
                1,
                Duration.ofMillis(200),
                Duration.ofMillis(20),
                Duration.ofMillis(50));
        queue.start();
    }

    @AfterEach
    void tearDown() {
        release.countDown();
        queue.stop();
    }

    @Test
    void outcomeEventsCarryTheirFields(CapturedOutput output) {
        UUID ready = upload(new IngestionResult.Ready(3, List.of()));
        UUID failed = upload(new IngestionResult.Failed(
                IngestionResult.Reason.UNREADABLE_PDF, ExtractionLimitException.Limit.CHARACTERS));
        UUID noText = upload(new IngestionResult.Failed(IngestionResult.Reason.NO_EXTRACTABLE_TEXT));
        UUID cancelled = upload(new IngestionResult.Cancelled(IngestionResult.Phase.EXTRACTING));
        UUID skipped = upload(new IngestionResult.Ready(1, List.of()));
        lifecycle.notClaimable.add(skipped);

        for (UUID id : List.of(ready, failed, noText, cancelled, skipped)) {
            queue.enqueue(id);
        }
        FakeDocumentLifecycle.await(
                () -> queue.status().active() == 0 && queue.status().queued() == 0, WAIT, "idle");

        assertThat(output.getAll())
                .containsPattern("INFO .*ingestion\\.started documentId=" + ready + " queueWaitMs=\\d+")
                .containsPattern(
                        "INFO .*ingestion\\.completed documentId=" + ready + " chunks=0 pages=3 durationMs=\\d+")
                .containsPattern(
                        "WARN .*ingestion\\.failed documentId=" + failed + " reason=UNREADABLE_PDF limit=characters")
                .containsPattern(
                        "WARN .*ingestion\\.failed documentId=" + noText + " reason=NO_EXTRACTABLE_TEXT limit=-")
                .containsPattern("INFO .*ingestion\\.cancelled documentId=" + cancelled + " phase=extracting")
                .containsPattern("INFO .*ingestion\\.skipped documentId=" + skipped + " status=not_pending")
                .doesNotContain(FILE_SENTINEL);
    }

    @Test
    void watchdogAndStatusWriteEventsCarryTheirFields(CapturedOutput output) {
        UUID hung = upload(null);
        queue.enqueue(hung);
        FakeDocumentLifecycle.await(() -> queue.status().abandoned() == 1, WAIT, "abandoned thread");
        UUID waiting = upload(new IngestionResult.Ready(1, List.of()));
        queue.enqueue(waiting);
        FakeDocumentLifecycle.await(() -> queue.status().stuck(), WAIT, "stuck flag");
        release.countDown();
        FakeDocumentLifecycle.await(() -> lifecycle.completed.contains(waiting), WAIT, "waiting completion");

        lifecycle.markFailedThrows = true;
        UUID unwritable = upload(new IngestionResult.Failed(IngestionResult.Reason.EMBEDDING_UNAVAILABLE));
        queue.enqueue(unwritable);
        FakeDocumentLifecycle.await(
                () -> output.getAll().contains("ingestion.status_write_failed documentId=" + unwritable),
                WAIT,
                "status write failure");

        assertThat(output.getAll())
                .containsPattern("WARN .*ingestion\\.extraction\\.abandoned documentId=" + hung)
                .containsPattern("WARN .*ingestion\\.failed documentId=" + hung + " reason=UNREADABLE_PDF limit=time")
                .containsPattern("WARN .*ingestion\\.extraction\\.stuck documentId=" + waiting)
                .containsPattern("ERROR .*ingestion\\.status_write_failed documentId=" + unwritable
                        + " error=IllegalStateException")
                .doesNotContain(FILE_SENTINEL)
                .doesNotContain("database down");
    }

    @Test
    void recoveryEventsCarryCountsAndIds(CapturedOutput output) throws IOException {
        UUID interrupted = UUID.randomUUID();
        lifecycle.unfinished = List.of(interrupted);
        uploads.ensureDirectories();
        Files.write(uploads.pathFor(UUID.randomUUID()), new byte[] {1});
        StartupRecovery recovery = new StartupRecovery(uploads, lifecycle);

        recovery.recover();
        lifecycle.unfinished = List.of();
        recovery.recover();

        assertThat(output.getAll())
                .containsPattern("WARN .*recovery\\.interrupted count=1 documentIds=\\[" + interrupted + "\\]")
                .containsPattern("INFO .*recovery\\.interrupted count=0 documentIds=\\[\\]")
                .containsPattern("INFO .*recovery\\.temp_swept count=1 failed=0")
                .containsPattern("INFO .*recovery\\.temp_swept count=0 failed=0");
    }

    private UUID upload(IngestionResult result) {
        UUID id = UUID.randomUUID();
        if (result != null) {
            results.put(id, result);
        }
        try {
            Files.write(uploads.pathFor(id), "%PDF-1.7".getBytes(StandardCharsets.US_ASCII));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return id;
    }
}
