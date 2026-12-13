package dev.docassistant.evaluation.library;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.docassistant.evaluation.CouldNotRunException;
import dev.docassistant.evaluation.client.ApiKey;
import dev.docassistant.evaluation.client.QuestionScope;
import dev.docassistant.evaluation.client.ServiceClient;
import dev.docassistant.evaluation.samples.SampleGenerator;
import dev.docassistant.evaluation.samples.SampleSet;
import dev.docassistant.evaluation.testing.FakeLibraryService;
import dev.docassistant.evaluation.testing.FakeServer;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LibrarySessionTest {

    private static final SampleSet SAMPLES = samples();

    private FakeLibraryService fake;
    private ServiceClient client;

    private static SampleSet samples() {
        Map<String, byte[]> map = new LinkedHashMap<>();
        map.put("one.pdf", SampleGenerator.generate("Sample one."));
        map.put("two.pdf", SampleGenerator.generate("Sample two."));
        map.put("three.pdf", SampleGenerator.generate("Sample three."));
        return new SampleSet(map);
    }

    @BeforeEach
    void start() {
        fake = new FakeLibraryService();
        client = client(Duration.ofMillis(400));
    }

    @AfterEach
    void stop() {
        client.close();
        fake.close();
    }

    private ServiceClient client(Duration limit) {
        return new ServiceClient(fake.baseUrl(), new ApiKey("sentinel-key"), Duration.ofSeconds(2), limit, limit);
    }

    private LibrarySession session(Duration readyTimeout) {
        return new LibrarySession(
                client, "ab12cd34", readyTimeout, Duration.ofMillis(5), System::nanoTime, d -> Thread.sleep(d));
    }

    @Test
    void uploadsEverySampleWaitsUntilReadyAndScopesToThemOnly() {
        FakeLibraryService.Doc unrelated = fake.preload("owner-notes.pdf", "ready");
        LibrarySession session = session(Duration.ofSeconds(5));

        session.preflight();
        session.prepare(SAMPLES);

        QuestionScope scope = session.scope();
        assertThat(scope.documentIds()).hasSize(3).doesNotContain(unrelated.id);
        assertThat(session.idsByFileName()).containsOnlyKeys("one.pdf", "two.pdf", "three.pdf");
        assertThat(session.fileNamesById().get(fake.byName("two.pdf").id)).isEqualTo("two.pdf");
        assertThat(fake.documents()).extracting(d -> d.status).containsOnly("ready");
    }

    @Test
    void cleanupDeletesUploadedDocumentsAndNeverAnUnrelatedOne() {
        FakeLibraryService.Doc unrelated = fake.preload("owner-notes.pdf", "ready");
        LibrarySession session = session(Duration.ofSeconds(5));
        session.preflight();
        session.prepare(SAMPLES);

        CleanupSummary summary = session.cleanup();

        assertThat(summary.deleted()).isEqualTo(3);
        assertThat(summary.reusedLeft()).isZero();
        assertThat(summary.notDeleted()).isEmpty();
        assertThat(fake.documents()).extracting(d -> d.id).containsExactly(unrelated.id);
    }

    @Test
    void aSampleTheLibraryAlreadyHoldsIsReusedAndNeverDeleted() {
        FakeLibraryService.Doc existing = fake.preload("two.pdf", "ready");
        LibrarySession session = session(Duration.ofSeconds(5));
        session.preflight();
        session.prepare(SAMPLES);

        assertThat(session.scope().documentIds()).contains(existing.id).hasSize(3);

        CleanupSummary summary = session.cleanup();

        assertThat(summary.deleted()).isEqualTo(2);
        assertThat(summary.reusedLeft()).isEqualTo(1);
        assertThat(fake.holds(existing.id)).isTrue();
        assertThat(fake.deleted).doesNotContain(existing.id);
    }

    @Test
    void aSampleThatEndsFailedStopsTheRunWithItsReasonAndCleanupStillWorks() {
        fake.failIngestionOf = "two.pdf";
        LibrarySession session = session(Duration.ofSeconds(5));
        session.preflight();

        assertThatThrownBy(() -> session.prepare(SAMPLES))
                .isInstanceOf(CouldNotRunException.class)
                .hasMessageContaining("two.pdf")
                .hasMessageContaining("UNREADABLE_PDF");

        CleanupSummary summary = session.cleanup();
        assertThat(summary.deleted()).isEqualTo(3);
        assertThat(fake.documents()).isEmpty();
    }

    @Test
    void aReadyTimeoutStopsTheRunNamingTheWaitingSamples() {
        fake.neverReady = true;
        LibrarySession session = session(Duration.ofMillis(150));
        session.preflight();

        assertThatThrownBy(() -> session.prepare(SAMPLES))
                .isInstanceOf(CouldNotRunException.class)
                .hasMessageContaining("not ready within 0 s")
                .hasMessageContaining("one.pdf, two.pdf, three.pdf");
        assertThat(session.cleanup().deleted()).isEqualTo(3);
    }

    @Test
    void theReadyWaitUsesTheInjectedClockAndSleeper() {
        fake.neverReady = true;
        AtomicLong now = new AtomicLong();
        LibrarySession session = new LibrarySession(
                client,
                "ab12cd34",
                Duration.ofSeconds(60),
                Duration.ofSeconds(2),
                now::get,
                d -> now.addAndGet(d.toNanos()));
        session.preflight();

        assertThatThrownBy(() -> session.prepare(SAMPLES))
                .isInstanceOf(CouldNotRunException.class)
                .hasMessageContaining("not ready within 60 s");
        // 60 s at one poll every 2 s is about 30 rounds of 3 status checks, with no real waiting.
        assertThat(now.get()).isGreaterThanOrEqualTo(Duration.ofSeconds(60).toNanos());
    }

    @Test
    void aRejectedKeyAtThePreflightStopsBeforeAnythingIsUploaded() {
        fake.rejectKey = true;
        LibrarySession session = session(Duration.ofSeconds(5));

        assertThatThrownBy(session::preflight)
                .isInstanceOf(CouldNotRunException.class)
                .hasMessageContaining("rejected the API key")
                .satisfies(
                        e -> assertThat(((CouldNotRunException) e).requestId()).startsWith("fake-"));
        assertThat(fake.server().requests()).hasSize(1);
        assertThat(session.cleanup().deleted()).isZero();
    }

    @Test
    void anUnreachableServiceStopsAtThePreflight() {
        String address = fake.baseUrl();
        fake.close();
        try (ServiceClient lonely = new ServiceClient(
                address,
                new ApiKey("sentinel-key"),
                Duration.ofSeconds(2),
                Duration.ofMillis(300),
                Duration.ofMillis(300))) {
            LibrarySession session = new LibrarySession(lonely, "ab12cd34", Duration.ofSeconds(5));

            assertThatThrownBy(session::preflight)
                    .isInstanceOf(CouldNotRunException.class)
                    .hasMessageContaining("UNREACHABLE");
        }
        fake = new FakeLibraryService();
    }

    @Test
    void aRejectedUploadStopsTheRunNamingTheSampleAndTheCode() {
        fake.rejectUploadOf = "two.pdf";
        LibrarySession session = session(Duration.ofSeconds(5));
        session.preflight();

        assertThatThrownBy(() -> session.prepare(SAMPLES))
                .isInstanceOf(CouldNotRunException.class)
                .hasMessageContaining("upload of two.pdf failed (EMPTY_UPLOAD)");
        // The first sample was already uploaded and is cleaned up; the later ones were never sent.
        assertThat(session.cleanup().deleted()).isEqualTo(1);
    }

    @Test
    void aLostUploadResponseStopsTheRunAndTheNextRunReusesTheSample() {
        fake.stallUploadAnswer = true;
        LibrarySession first = session(Duration.ofSeconds(5));
        first.preflight();

        assertThatThrownBy(() -> first.prepare(SAMPLES))
                .isInstanceOf(CouldNotRunException.class)
                .hasMessageContaining("one.pdf was lost")
                .hasMessageContaining("next run will reuse it");
        assertThat(first.cleanup().deleted()).isZero();
        assertThat(fake.byName("one.pdf")).isNotNull();

        fake.stallUploadAnswer = false;
        LibrarySession second = session(Duration.ofSeconds(5));
        second.preflight();
        second.prepare(SAMPLES);
        CleanupSummary summary = second.cleanup();

        assertThat(summary.reusedLeft()).isEqualTo(1);
        assertThat(summary.deleted()).isEqualTo(2);
        assertThat(fake.byName("one.pdf")).isNotNull();
    }

    @Test
    void aDeleteThatFailsIsListedAndTheOthersStillGo() {
        LibrarySession session = session(Duration.ofSeconds(5));
        session.preflight();
        session.prepare(SAMPLES);
        String stuck = fake.byName("two.pdf").id;
        fake.failDeleteOf = stuck;

        CleanupSummary summary = session.cleanup();

        assertThat(summary.deleted()).isEqualTo(2);
        assertThat(summary.notDeleted()).containsExactly(stuck);
        assertThat(fake.documents()).extracting(d -> d.id).containsExactly(stuck);
    }

    @Test
    void aDocumentThatIsAlreadyGoneCountsAsDeleted() {
        LibrarySession session = session(Duration.ofSeconds(5));
        session.preflight();
        session.prepare(SAMPLES);
        client.deleteDocument(fake.byName("one.pdf").id, "eval-ab12cd34-manual");

        CleanupSummary summary = session.cleanup();

        assertThat(summary.deleted()).isEqualTo(3);
        assertThat(summary.notDeleted()).isEmpty();
    }

    @Test
    void cleanupRunsOnceAndTheSecondCallDoesNotCallTheServiceAgain() {
        LibrarySession session = session(Duration.ofSeconds(5));
        session.preflight();
        session.prepare(SAMPLES);
        CleanupSummary first = session.cleanup();
        int requests = fake.server().requests().size();

        assertThat(session.cleanup()).isSameAs(first);
        assertThat(fake.server().requests()).hasSize(requests);
    }

    @Test
    void everyRequestIdUsesTheDocumentedFormAndStaysShort() {
        LibrarySession session = session(Duration.ofSeconds(5));
        session.preflight();
        session.prepare(SAMPLES);
        session.cleanup();

        List<String> ids = fake.server().requests().stream()
                .map(seen -> seen.header("X-Request-Id"))
                .distinct()
                .toList();

        assertThat(ids).contains("eval-ab12cd34-list", "eval-ab12cd34-up1", "eval-ab12cd34-st3", "eval-ab12cd34-del2");
        assertThat(ids).allMatch(id -> id.matches("[A-Za-z0-9-]{1,24}"));
        assertThat(FakeServer.id(1)).hasSize(36);
    }
}
