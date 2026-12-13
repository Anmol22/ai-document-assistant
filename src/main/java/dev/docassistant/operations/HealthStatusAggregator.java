package dev.docassistant.operations;

/**
 * Works out the overall health from the two component statuses (BR18.1, NFR12.15). One pure function with no
 * input that can fail:
 *
 * <table>
 *   <caption>The four rows</caption>
 *   <tr><th>db</th><th>lmStudio</th><th>overall</th><th>HTTP</th></tr>
 *   <tr><td>UP</td><td>UP</td><td>UP</td><td>200</td></tr>
 *   <tr><td>UP</td><td>DOWN</td><td>DEGRADED</td><td>503</td></tr>
 *   <tr><td>DOWN</td><td>UP</td><td>DOWN</td><td>503</td></tr>
 *   <tr><td>DOWN</td><td>DOWN</td><td>DOWN</td><td>503</td></tr>
 * </table>
 */
public final class HealthStatusAggregator {

    private HealthStatusAggregator() {}

    public static HealthStatus aggregate(ComponentStatus db, ComponentStatus lmStudio) {
        if (db != ComponentStatus.UP) {
            return HealthStatus.DOWN;
        }
        return lmStudio == ComponentStatus.UP ? HealthStatus.UP : HealthStatus.DEGRADED;
    }

    /** 200 for {@code UP}, 503 for anything else (contract C1). */
    public static int httpStatus(HealthStatus status) {
        return status == HealthStatus.UP ? 200 : 503;
    }
}
