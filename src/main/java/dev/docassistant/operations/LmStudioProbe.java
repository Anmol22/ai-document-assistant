package dev.docassistant.operations;

import dev.docassistant.gateway.ModelGateway;
import java.util.function.LongSupplier;

/**
 * The LM Studio health probe (BR18.3, NFR6.12, NFR12.14, NFR12.18). It asks the gateway's time-limited
 * {@link ModelGateway#isReachable(java.time.Duration)}, so the probe uses the validated, allow-listed base URL
 * and the no-redirect transport, never the chat slot and never a retry.
 *
 * <p>The answer, up or down, is reused for {@code health.cache-ttl}, so a health call causes at most one LM Studio
 * request per window, however many callers there are; callers that arrive while the probe runs share it (see
 * {@link SingleFlightProbe}). The result is dated with an injected monotonic clock, so a change of the system
 * clock never makes a result look fresh or stale, and a recovered LM Studio shows {@code UP} at the first
 * request after the window ends. Nothing is cached before the first request.
 */
final class LmStudioProbe implements AutoCloseable {

    private record Cached(ComponentStatus status, long checkedAtNanos) {}

    private final ModelGateway gateway;
    private final HealthProperties properties;
    private final SingleFlightProbe flight;
    private final LongSupplier nanoClock;
    private volatile Cached cached;

    LmStudioProbe(ModelGateway gateway, HealthProperties properties, SingleFlightProbe flight, LongSupplier nanoClock) {
        this.gateway = gateway;
        this.properties = properties;
        this.flight = flight;
        this.nanoClock = nanoClock;
    }

    /** The cached answer while it is fresh; otherwise starts (or joins) the one probe, without waiting. */
    PendingStatus begin() {
        Cached last = cached;
        if (last != null
                && nanoClock.getAsLong() - last.checkedAtNanos()
                        < properties.cacheTtl().toNanos()) {
            return PendingStatus.of(last.status());
        }
        SingleFlightProbe.Flight started = flight.start(() -> gateway.isReachable(properties.probeTimeout()));
        return () -> {
            ComponentStatus status = flight.await(started);
            cached = new Cached(status, nanoClock.getAsLong());
            return status;
        };
    }

    ComponentStatus status() {
        return begin().await();
    }

    @Override
    public void close() {
        flight.close();
    }
}
