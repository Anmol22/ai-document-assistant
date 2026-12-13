package dev.docassistant.operations;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;

/**
 * The database health probe: one {@code SELECT 1} on a connection of its own (BR18.3, NFR1.13, NFR6.13,
 * NFR12.14, performance-design section 3).
 *
 * <p>The pool has exactly one connection and belongs to this object. It is a plain object and <b>not</b> a
 * {@code DataSource} bean: Spring Boot's own data source backs off when the application declares one, so a bean
 * would put the data endpoints and Flyway onto this one-connection pool. Nothing injects it. It is built from
 * the same {@link DataSourceProperties} as the main pool, so a database that is down is down for both, and
 * {@code initializationFailTimeout = -1} keeps a database that is down at startup from stopping the service
 * (the main pool and Flyway decide startup); the pool then simply reports {@code DOWN} until it connects.
 *
 * <p>One deadline: the wait for the connection is {@code probeTimeout} minus one second (at least 250 ms,
 * Hikari's minimum) and the query gets the whole seconds that remain (at least one, the driver counts in
 * seconds), so the probe ends within {@code probeTimeout} (for a limit of 2 s or more). The driver's socket
 * timeout is the query timeout plus one second, as a last resort. If the main pool is exhausted by data
 * requests, health is not affected.
 */
final class DbProbe implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(DbProbe.class);
    private static final long MIN_CONNECTION_WAIT_MS = 250;

    private final HikariDataSource pool;
    private final int queryTimeoutSeconds;
    private final SingleFlightProbe flight;

    DbProbe(DataSourceProperties dataSource, HealthProperties health, SingleFlightProbe flight) {
        this.flight = flight;
        long connectionWaitMs = connectionWaitMillis(health.probeTimeout());
        this.queryTimeoutSeconds = queryTimeoutSeconds(health.probeTimeout());

        HikariConfig config = new HikariConfig();
        config.setPoolName("health");
        config.setJdbcUrl(dataSource.determineUrl());
        config.setUsername(dataSource.determineUsername());
        config.setPassword(dataSource.determinePassword());
        config.setMaximumPoolSize(1);
        config.setMinimumIdle(1);
        config.setConnectionTimeout(connectionWaitMs);
        config.setValidationTimeout(connectionWaitMs);
        config.setInitializationFailTimeout(-1);
        config.addDataSourceProperty("connectTimeout", Long.toString(Math.max(1, (connectionWaitMs + 999) / 1000)));
        config.addDataSourceProperty("socketTimeout", Integer.toString(queryTimeoutSeconds + 1));
        this.pool = new HikariDataSource(config);
    }

    /** The wait for the one connection: {@code probeTimeout} minus one second, never below 250 ms. */
    static long connectionWaitMillis(Duration probeTimeout) {
        return Math.max(MIN_CONNECTION_WAIT_MS, probeTimeout.toMillis() - 1000);
    }

    /** The whole seconds of the limit that remain after the connection wait, never below one. */
    static int queryTimeoutSeconds(Duration probeTimeout) {
        long remainingMs = probeTimeout.toMillis() - connectionWaitMillis(probeTimeout);
        return (int) Math.max(1, remainingMs / 1000);
    }

    /** Starts the probe, or joins the one in flight, without waiting. */
    PendingStatus begin() {
        SingleFlightProbe.Flight started = flight.start(this::select);
        return () -> flight.await(started);
    }

    ComponentStatus status() {
        return begin().await();
    }

    private boolean select() {
        try (Connection connection = pool.getConnection();
                Statement statement = connection.createStatement()) {
            statement.setQueryTimeout(queryTimeoutSeconds);
            try (ResultSet result = statement.executeQuery("SELECT 1")) {
                return result.next() && result.getInt(1) == 1;
            }
        } catch (SQLException | RuntimeException e) {
            // Never the message: a driver message can carry the host or the user name.
            LOG.debug("health.db.failed error={}", e.getClass().getSimpleName());
            return false;
        }
    }

    /** The configured maximum size of the health pool: always one. */
    int poolMaximumSize() {
        return pool.getMaximumPoolSize();
    }

    /** The connections the health pool holds right now: at most one. */
    int poolConnections() {
        return pool.getHikariPoolMXBean() == null
                ? 0
                : pool.getHikariPoolMXBean().getTotalConnections();
    }

    @Override
    public void close() {
        try {
            pool.close();
        } finally {
            flight.close();
        }
    }
}
