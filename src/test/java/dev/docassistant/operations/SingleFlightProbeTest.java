package dev.docassistant.operations;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class SingleFlightProbeTest {

    private static final Duration PROBE_TIMEOUT = Duration.ofMillis(100);

    private final AtomicLong clock = new AtomicLong();
    private final SingleFlightProbe probe = new SingleFlightProbe("test", PROBE_TIMEOUT, clock::get);
    private final List<CountDownLatch> toRelease = new ArrayList<>();

    @AfterEach
    void releaseEveryStuckProbe() {
        toRelease.forEach(CountDownLatch::countDown);
        probe.close();
    }

    @Test
    void aHundredCallersShareOneProbeAndItsResult() throws Exception {
        AtomicInteger runs = new AtomicInteger();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = latch();
        SingleFlightProbe.Flight first = probe.start(() -> {
            runs.incrementAndGet();
            started.countDown();
            await(release);
            return true;
        });
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        List<SingleFlightProbe.Flight> joined = new ArrayList<>();
        for (int i = 0; i < 99; i++) {
            joined.add(probe.start(() -> {
                runs.incrementAndGet();
                return false;
            }));
        }
        assertThat(joined).allSatisfy(flight -> assertThat(flight).isSameAs(first));
        ExecutorService callers = Executors.newFixedThreadPool(10);
        try {
            List<CompletableFuture<ComponentStatus>> answers = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                answers.add(CompletableFuture.supplyAsync(() -> probe.await(first), callers));
            }
            release.countDown();
            for (CompletableFuture<ComponentStatus> answer : answers) {
                assertThat(answer.get(5, TimeUnit.SECONDS)).isEqualTo(ComponentStatus.UP);
            }
        } finally {
            callers.shutdownNow();
        }
        assertThat(runs).hasValue(1);
    }

    @Test
    void aHungProbeIsNotJoinedForeverTheCallerAnswersDownAndALaterCallerJoinsTheSameProbe() throws Exception {
        AtomicInteger runs = new AtomicInteger();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = latch();
        SingleFlightProbe.Flight hung = probe.start(() -> {
            runs.incrementAndGet();
            started.countDown();
            await(release);
            return true;
        });
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        long begin = System.nanoTime();
        ComponentStatus answer = probe.await(hung);
        long waitedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);

        assertThat(answer).isEqualTo(ComponentStatus.DOWN);
        assertThat(waitedMs).isBetween(500L, 3_000L);
        // The marker stays: the probe thread has not ended, so no second probe starts for a later caller.
        assertThat(probe.inFlight()).isTrue();
        SingleFlightProbe.Flight later = probe.start(() -> {
            runs.incrementAndGet();
            return true;
        });
        assertThat(later).isSameAs(hung);
        assertThat(runs).hasValue(1);
        assertThat(probe.activeThreads()).isEqualTo(1);
    }

    @Test
    void theMarkerClearsWhenTheProbeThreadEnds() throws Exception {
        CountDownLatch release = latch();
        SingleFlightProbe.Flight flight = probe.start(() -> {
            await(release);
            return true;
        });
        assertThat(probe.inFlight()).isTrue();

        release.countDown();

        assertThat(probe.await(flight)).isEqualTo(ComponentStatus.UP);
        awaitCondition(() -> !probe.inFlight());
        SingleFlightProbe.Flight next = probe.start(() -> false);
        assertThat(next).isNotSameAs(flight);
        assertThat(probe.await(next)).isEqualTo(ComponentStatus.DOWN);
    }

    @Test
    void aBackstopClearsADeadMarkerAndAThirdAttemptWithTwoStuckThreadsAnswersDown(CapturedOutput output)
            throws Exception {
        AtomicInteger runs = new AtomicInteger();
        CountDownLatch bothStarted = new CountDownLatch(2);
        CountDownLatch release = latch();
        java.util.function.BooleanSupplier stuck = () -> {
            runs.incrementAndGet();
            bothStarted.countDown();
            await(release);
            return true;
        };

        SingleFlightProbe.Flight first = probe.start(stuck);
        // Younger than twice the probe time: still joined.
        clock.addAndGet(PROBE_TIMEOUT.toNanos());
        assertThat(probe.start(stuck)).isSameAs(first);
        // Past the backstop: the dead marker is cleared and a second thread starts.
        clock.addAndGet(PROBE_TIMEOUT.toNanos());
        SingleFlightProbe.Flight second = probe.start(stuck);
        assertThat(second).isNotSameAs(first);
        assertThat(bothStarted.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(probe.activeThreads()).isEqualTo(2);

        // Past the second backstop with both threads still stuck: the attempt is refused at once.
        clock.addAndGet(2 * PROBE_TIMEOUT.toNanos());
        long begin = System.nanoTime();
        ComponentStatus third = probe.run(stuck);
        long waitedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);

        assertThat(third).isEqualTo(ComponentStatus.DOWN);
        assertThat(waitedMs).isLessThan(400);
        assertThat(runs).hasValue(2);
        assertThat(probe.activeThreads()).isEqualTo(2);
        assertThat(output.getAll()).contains("health.probe.refused kind=test");
    }

    @Test
    void aProbeThatThrowsAnswersDownAndFreesTheMarker() throws Exception {
        ComponentStatus answer = probe.run(() -> {
            throw new IllegalStateException("probe failed");
        });

        assertThat(answer).isEqualTo(ComponentStatus.DOWN);
        awaitCondition(() -> !probe.inFlight());
        assertThat(probe.run(() -> true)).isEqualTo(ComponentStatus.UP);
    }

    @Test
    void anInterruptedCallerAnswersDownAndKeepsItsInterruptFlag() {
        CountDownLatch release = latch();
        SingleFlightProbe.Flight flight = probe.start(() -> {
            await(release);
            return true;
        });
        Thread.currentThread().interrupt();
        try {
            assertThat(probe.await(flight)).isEqualTo(ComponentStatus.DOWN);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    private CountDownLatch latch() {
        CountDownLatch latch = new CountDownLatch(1);
        toRelease.add(latch);
        return latch;
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void awaitCondition(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }
}
