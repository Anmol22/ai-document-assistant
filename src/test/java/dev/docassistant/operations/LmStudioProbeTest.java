package dev.docassistant.operations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.docassistant.gateway.ModelGateway;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class LmStudioProbeTest {

    private static final Duration TTL = Duration.ofSeconds(10);
    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(2);

    private final AtomicLong clock = new AtomicLong();
    private final ModelGateway gateway = mock(ModelGateway.class);
    private final HealthProperties properties = new HealthProperties(TTL, PROBE_TIMEOUT);
    private final LmStudioProbe probe = new LmStudioProbe(
            gateway, properties, new SingleFlightProbe("lmstudio", PROBE_TIMEOUT, clock::get), clock::get);

    @AfterEach
    void close() {
        probe.close();
    }

    @Test
    void theFirstCallProbesWithTheConfiguredTimeLimitAndAFreshResultIsReused() {
        when(gateway.isReachable(any(Duration.class))).thenReturn(true);

        assertThat(probe.status()).isEqualTo(ComponentStatus.UP);
        clock.addAndGet(TTL.toNanos() - 1);
        assertThat(probe.status()).isEqualTo(ComponentStatus.UP);
        assertThat(probe.status()).isEqualTo(ComponentStatus.UP);

        verify(gateway, times(1)).isReachable(PROBE_TIMEOUT);
    }

    @Test
    void aStaleResultIsProbedAgainAndARecoveredLmStudioShowsUpWithoutARestart() {
        when(gateway.isReachable(any(Duration.class))).thenReturn(false).thenReturn(true);

        assertThat(probe.status()).isEqualTo(ComponentStatus.DOWN);
        // A DOWN result is cached for the same window as an UP one.
        clock.addAndGet(TTL.toNanos() - 1);
        assertThat(probe.status()).isEqualTo(ComponentStatus.DOWN);
        verify(gateway, times(1)).isReachable(any(Duration.class));

        clock.addAndGet(1);
        assertThat(probe.status()).isEqualTo(ComponentStatus.UP);
        verify(gateway, times(2)).isReachable(any(Duration.class));
    }

    @Test
    void aProbeThatThrowsIsDownAndIsCachedLikeAnyOtherResult() {
        when(gateway.isReachable(any(Duration.class))).thenThrow(new IllegalStateException("gateway exploded"));

        assertThat(probe.status()).isEqualTo(ComponentStatus.DOWN);
        assertThat(probe.status()).isEqualTo(ComponentStatus.DOWN);

        verify(gateway, times(1)).isReachable(any(Duration.class));
    }

    @Test
    void manyCallersDuringOneProbeShareItAndCauseOneRequest() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(gateway.isReachable(any(Duration.class))).thenAnswer(call -> {
            inside.countDown();
            release.await(10, TimeUnit.SECONDS);
            return true;
        });

        List<PendingStatus> pending = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            pending.add(probe.begin());
        }
        assertThat(inside.await(5, TimeUnit.SECONDS)).isTrue();
        release.countDown();

        assertThat(pending).allSatisfy(p -> assertThat(p.await()).isEqualTo(ComponentStatus.UP));
        verify(gateway, times(1)).isReachable(any(Duration.class));
    }

    @Test
    void aHungGatewayAnswersDownAtTheCallerLimitNotLater() {
        CountDownLatch release = new CountDownLatch(1);
        when(gateway.isReachable(any(Duration.class))).thenAnswer(call -> {
            release.await(10, TimeUnit.SECONDS);
            return true;
        });
        LmStudioProbe quick = new LmStudioProbe(
                gateway,
                new HealthProperties(TTL, Duration.ofMillis(100)),
                new SingleFlightProbe("lmstudio-quick", Duration.ofMillis(100), clock::get),
                clock::get);
        try {
            long begin = System.nanoTime();
            ComponentStatus status = quick.status();
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);

            assertThat(status).isEqualTo(ComponentStatus.DOWN);
            assertThat(elapsedMs).isBetween(500L, 3_000L);
        } finally {
            release.countDown();
            quick.close();
        }
    }

    @Test
    void theClockIsMonotonicNanosNotWallTimeSoOnlyItsReadingsDecideFreshness() {
        when(gateway.isReachable(any(Duration.class))).thenReturn(true);
        clock.set(Long.MAX_VALUE / 4);

        assertThat(probe.status()).isEqualTo(ComponentStatus.UP);
        clock.addAndGet(TTL.toNanos());
        assertThat(probe.status()).isEqualTo(ComponentStatus.UP);

        verify(gateway, times(2)).isReachable(any(Duration.class));
    }
}
