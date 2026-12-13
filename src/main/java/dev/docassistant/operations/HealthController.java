package dev.docassistant.operations;

import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The one public health answer (contract C1, BR18.1 to BR18.4). It maps exactly {@code /actuator/health}; there
 * is no Spring Boot Actuator, so no other management path exists (security-design section 4).
 *
 * <p>Both probes are started first and awaited second, so they run at the same time. The whole call runs inside
 * a {@code try} that catches {@link Throwable}: a probe that cannot run, a result that cannot be read or a body
 * that cannot be built becomes {@code DOWN} for that component, and the answer keeps its shape. Health never
 * answers {@code 500} and never exposes an error (NFR12.15). The body holds statuses only.
 */
@RestController
class HealthController {

    private static final Logger LOG = LoggerFactory.getLogger(HealthController.class);

    private final DbProbe dbProbe;
    private final LmStudioProbe lmStudioProbe;
    private final HealthTransitionLogger transitions;

    HealthController(DbProbe dbProbe, LmStudioProbe lmStudioProbe, HealthTransitionLogger transitions) {
        this.dbProbe = dbProbe;
        this.lmStudioProbe = lmStudioProbe;
        this.transitions = transitions;
    }

    @GetMapping("/actuator/health")
    ResponseEntity<HealthReport> health() {
        HealthReport report;
        try {
            PendingStatus db = begin(dbProbe::begin);
            PendingStatus lmStudio = begin(lmStudioProbe::begin);
            report = HealthReport.of(await(db), await(lmStudio));
        } catch (Throwable failure) {
            LOG.warn("health.failed error={}", failure.getClass().getSimpleName());
            report = HealthReport.of(ComponentStatus.DOWN, ComponentStatus.DOWN);
        }
        observe(report);
        return ResponseEntity.status(HealthStatusAggregator.httpStatus(report.status()))
                .cacheControl(CacheControl.noStore())
                .body(report);
    }

    private void observe(HealthReport report) {
        try {
            transitions.observe("db", report.components().get("db").status());
            transitions.observe("lmStudio", report.components().get("lmStudio").status());
        } catch (Throwable failure) {
            LOG.warn("health.log.failed error={}", failure.getClass().getSimpleName());
        }
    }

    private static PendingStatus begin(Supplier<PendingStatus> probe) {
        try {
            return probe.get();
        } catch (Throwable failure) {
            return PendingStatus.of(ComponentStatus.DOWN);
        }
    }

    private static ComponentStatus await(PendingStatus pending) {
        try {
            ComponentStatus status = pending.await();
            return status == null ? ComponentStatus.DOWN : status;
        } catch (Throwable failure) {
            return ComponentStatus.DOWN;
        }
    }
}
