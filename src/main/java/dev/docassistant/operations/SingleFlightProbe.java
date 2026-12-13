package dev.docassistant.operations;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs one kind of health probe so that it cannot pile up (BR18.3, NFR6.12, NFR12.14, reliability-design section
 * 1).
 *
 * <ul>
 *   <li><b>One in flight.</b> Callers that arrive while a probe runs join it and share its result.
 *   <li><b>The marker is the thread.</b> A probe is "in flight" until its thread ends, not until a caller's
 *       wait runs out. A caller whose wait runs out ({@code probeTimeout} plus 500 ms) answers {@code DOWN} and
 *       leaves the probe running; a later caller joins that same probe instead of starting a second one. The
 *       probe itself has hard timeouts of its own, so its thread ends.
 *   <li><b>A backstop.</b> If a marker is still set after twice the probe time (a probe that ignores its
 *       timeouts), it is cleared with a compare-and-set, so a dead probe cannot block health for good.
 *   <li><b>A fixed, small footprint.</b> At most two threads per probe kind and no queue. When both are stuck, a
 *       new attempt is refused at once, answers {@code DOWN} and logs one {@code WARN} line naming the kind.
 * </ul>
 */
final class SingleFlightProbe implements AutoCloseable {

    /** Extra time a caller waits beyond the probe timeout before it gives up (reliability-design section 1). */
    static final Duration CALLER_GRACE = Duration.ofMillis(500);

    static final int MAX_THREADS = 2;

    private static final Logger LOG = LoggerFactory.getLogger(SingleFlightProbe.class);

    /** One probe run; {@code result} completes with {@code true} when the dependency is up. */
    static final class Flight {
        private final CompletableFuture<Boolean> result = new CompletableFuture<>();
        private final long startedNanos;

        Flight(long startedNanos) {
            this.startedNanos = startedNanos;
        }
    }

    private final String kind;
    private final Duration probeTimeout;
    private final LongSupplier nanoClock;
    private final ThreadPoolExecutor executor;
    private final AtomicReference<Flight> current = new AtomicReference<>();

    SingleFlightProbe(String kind, Duration probeTimeout, LongSupplier nanoClock) {
        this.kind = kind;
        this.probeTimeout = probeTimeout;
        this.nanoClock = nanoClock;
        AtomicInteger threadNumber = new AtomicInteger();
        ThreadFactory threads = task -> {
            Thread thread = new Thread(task, "health-" + kind + "-" + threadNumber.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        // No queue: a hand-off queue means a task is accepted only when a thread is free to take it.
        this.executor = new ThreadPoolExecutor(
                0,
                MAX_THREADS,
                30,
                TimeUnit.SECONDS,
                new SynchronousQueue<>(),
                threads,
                new ThreadPoolExecutor.AbortPolicy());
    }

    /** Joins the probe in flight or starts one. Never throws and never blocks. */
    Flight start(BooleanSupplier probe) {
        while (true) {
            Flight existing = current.get();
            if (existing != null) {
                if (!existing.result.isDone() && !isStale(existing)) {
                    return existing;
                }
                // Finished (its thread is just ending) or past the backstop: replace it.
                current.compareAndSet(existing, null);
                continue;
            }
            Flight flight = new Flight(nanoClock.getAsLong());
            if (!current.compareAndSet(null, flight)) {
                continue;
            }
            launch(flight, probe);
            return flight;
        }
    }

    private void launch(Flight flight, BooleanSupplier probe) {
        try {
            executor.execute(() -> {
                try {
                    flight.result.complete(probe.getAsBoolean());
                } catch (Throwable failure) {
                    LOG.debug(
                            "health.probe.failed kind={} error={}",
                            kind,
                            failure.getClass().getSimpleName());
                    flight.result.complete(false);
                } finally {
                    current.compareAndSet(flight, null);
                }
            });
        } catch (RejectedExecutionException refused) {
            LOG.warn("health.probe.refused kind={} reason=probe_threads_stuck", kind);
            flight.result.complete(false);
            current.compareAndSet(flight, null);
        }
    }

    /** Waits for the flight for at most {@code probeTimeout} plus the grace; any failure is {@code DOWN}. */
    ComponentStatus await(Flight flight) {
        long waitNanos = probeTimeout.plus(CALLER_GRACE).toNanos();
        try {
            return flight.result.get(waitNanos, TimeUnit.NANOSECONDS) ? ComponentStatus.UP : ComponentStatus.DOWN;
        } catch (TimeoutException timedOut) {
            LOG.debug("health.probe.timeout kind={}", kind);
            return ComponentStatus.DOWN;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return ComponentStatus.DOWN;
        } catch (ExecutionException | RuntimeException failure) {
            return ComponentStatus.DOWN;
        }
    }

    ComponentStatus run(BooleanSupplier probe) {
        return await(start(probe));
    }

    /** True while a probe is marked in flight. */
    boolean inFlight() {
        return current.get() != null;
    }

    /** Probe threads that exist right now (running probes). */
    int activeThreads() {
        return executor.getActiveCount();
    }

    private boolean isStale(Flight flight) {
        return nanoClock.getAsLong() - flight.startedNanos >= 2 * probeTimeout.toNanos();
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
