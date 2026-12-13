package dev.docassistant.evaluation.library;

import dev.docassistant.evaluation.CouldNotRunException;
import dev.docassistant.evaluation.client.CallInfo;
import dev.docassistant.evaluation.client.CallKind;
import dev.docassistant.evaluation.client.QuestionScope;
import dev.docassistant.evaluation.client.ServiceClient;
import dev.docassistant.evaluation.client.ServiceClient.DocumentState;
import dev.docassistant.evaluation.client.ServiceClient.UploadResult;
import dev.docassistant.evaluation.samples.SampleSet;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * The run's view of the document library (BR21): confirm the service answers, upload each sample or reuse one the
 * library already holds, wait until all are ready, and at the end delete only the documents this run uploaded. Every
 * entry is recorded the moment the service names it, so cleanup also works after a stop.
 */
public final class LibrarySession {

    /** Waits between status polls; replaceable so tests need no real waiting. */
    @FunctionalInterface
    public interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    private static final String PREFLIGHT_PART = "list";

    private final ServiceClient client;
    private final String tag;
    private final Duration readyTimeout;
    private final Duration pollInterval;
    private final LongSupplier nanoClock;
    private final Sleeper sleeper;
    private final List<Slot> slots = new ArrayList<>();
    private CleanupSummary cleanup;

    /** One sample's place in this session; {@code number} is its 1-based position in upload order. */
    private record Slot(int number, LibraryEntry entry) {}

    public LibrarySession(ServiceClient client, String tag, Duration readyTimeout) {
        this(client, tag, readyTimeout, Duration.ofSeconds(2), System::nanoTime, duration -> Thread.sleep(duration));
    }

    public LibrarySession(
            ServiceClient client,
            String tag,
            Duration readyTimeout,
            Duration pollInterval,
            LongSupplier nanoClock,
            Sleeper sleeper) {
        this.client = client;
        this.tag = tag;
        this.readyTimeout = readyTimeout;
        this.pollInterval = pollInterval;
        this.nanoClock = nanoClock;
        this.sleeper = sleeper;
    }

    private String requestId(String part) {
        return "eval-" + tag + "-" + part;
    }

    /** BR21.2: the service answers and accepts the key. The returned list is not kept or used. */
    public void preflight() {
        CallInfo info = client.listDocuments(requestId(PREFLIGHT_PART));
        if (info.ok()) {
            return;
        }
        if (info.kind() == CallKind.HTTP_ERROR && info.httpStatus() == 401) {
            throw new CouldNotRunException("the service rejected the API key (UNAUTHORIZED)", info.requestId());
        }
        throw new CouldNotRunException(
                "the service could not be asked for its document list (" + info.errorCode() + ")", info.requestId());
    }

    /** BR21.3 and BR21.4: upload or reuse each sample in order, then wait until every one is ready. */
    public void prepare(SampleSet samples) {
        int number = 0;
        for (String name : samples.names()) {
            number++;
            UploadResult result = client.upload(name, samples.pdf(name), requestId("up" + number));
            CallInfo info = result.info();
            if (info.ok() && result.documentId() != null) {
                slots.add(new Slot(number, new UploadedDocument(name, result.documentId())));
            } else if (info.httpStatus() == 409
                    && "DUPLICATE_DOCUMENT".equals(info.errorCode())
                    && result.existingDocumentId() != null) {
                slots.add(new Slot(number, new ReusedDocument(name, result.existingDocumentId())));
            } else if (info.kind() == CallKind.CLIENT_TIMEOUT) {
                // NFR12.23: the sample may exist now. Never guess its id; the next run finds it as a duplicate.
                throw new CouldNotRunException(
                        "the answer to the upload of " + name + " was lost (" + info.errorCode()
                                + "); the sample may be in the library and the next run will reuse it",
                        info.requestId());
            } else {
                throw new CouldNotRunException(
                        "the upload of " + name + " failed (" + info.errorCode() + ")", info.requestId());
            }
        }
        awaitReady();
    }

    private void awaitReady() {
        long deadline = nanoClock.getAsLong() + readyTimeout.toNanos();
        Set<Integer> ready = new LinkedHashSet<>();
        while (true) {
            for (Slot slot : slots) {
                if (ready.contains(slot.number())) {
                    continue;
                }
                DocumentState state = client.getDocument(slot.entry().documentId(), requestId("st" + slot.number()));
                if (!state.info().ok()) {
                    throw new CouldNotRunException(
                            "the status check of " + slot.entry().sampleFileName() + " failed ("
                                    + state.info().errorCode() + ")",
                            state.info().requestId());
                }
                if ("failed".equals(state.status())) {
                    throw new CouldNotRunException("the sample " + slot.entry().sampleFileName()
                            + " could not be processed (" + state.failureReason() + ")");
                }
                if ("ready".equals(state.status())) {
                    ready.add(slot.number());
                }
            }
            if (ready.size() == slots.size()) {
                return;
            }
            if (nanoClock.getAsLong() - deadline >= 0) {
                List<String> waiting = new ArrayList<>();
                for (Slot slot : slots) {
                    if (!ready.contains(slot.number())) {
                        waiting.add(slot.entry().sampleFileName());
                    }
                }
                throw new CouldNotRunException("the samples were not ready within " + readyTimeout.toSeconds()
                        + " s (waiting for " + String.join(", ", waiting) + ")");
            }
            try {
                sleeper.sleep(pollInterval);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CouldNotRunException("the wait for the samples was interrupted");
            }
        }
    }

    /** The scope of every question: the ids of all entries and no others (BR21.5). */
    public QuestionScope scope() {
        Set<String> ids = new LinkedHashSet<>();
        slots.forEach(slot -> ids.add(slot.entry().documentId()));
        return new QuestionScope(ids);
    }

    /** The document id of every sample, by file name. */
    public Map<String, String> idsByFileName() {
        Map<String, String> map = new LinkedHashMap<>();
        slots.forEach(
                slot -> map.put(slot.entry().sampleFileName(), slot.entry().documentId()));
        return map;
    }

    /** The sample file name of every document id, for the report. */
    public Map<String, String> fileNamesById() {
        Map<String, String> map = new LinkedHashMap<>();
        slots.forEach(slot -> map.put(slot.entry().documentId(), slot.entry().sampleFileName()));
        return map;
    }

    /**
     * BR21.6: deletes every uploaded entry and nothing else, whatever the outcome of the run. A 404 counts as already
     * gone; a failed delete is listed and does not stop the others. A second call returns the first result.
     */
    public CleanupSummary cleanup() {
        if (cleanup != null) {
            return cleanup;
        }
        int deleted = 0;
        int reused = 0;
        List<String> notDeleted = new ArrayList<>();
        for (Slot slot : slots) {
            if (slot.entry() instanceof UploadedDocument uploaded) {
                if (delete(uploaded, slot.number())) {
                    deleted++;
                } else {
                    notDeleted.add(uploaded.documentId());
                }
            } else {
                reused++;
            }
        }
        cleanup = new CleanupSummary(deleted, reused, notDeleted);
        return cleanup;
    }

    /** The one delete: it accepts only an {@link UploadedDocument}, so a reused entry cannot reach it. */
    private boolean delete(UploadedDocument document, int number) {
        CallInfo info = client.deleteDocument(document.documentId(), requestId("del" + number));
        return info.ok() || (info.kind() == CallKind.HTTP_ERROR && info.httpStatus() == 404);
    }
}
