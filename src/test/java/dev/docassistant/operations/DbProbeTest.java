package dev.docassistant.operations;

import static org.assertj.core.api.Assertions.assertThat;

import dev.docassistant.support.PostgresIntegrationTest;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Runs the real probe against the shared pgvector container (needs Docker Desktop; no LM Studio). */
@ExtendWith(OutputCaptureExtension.class)
class DbProbeTest {

    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(2);

    @Test
    void aHealthyDatabaseIsUpOnEveryCallAndThePoolHasOneConnection() {
        try (DbProbe probe = probe(healthyDataSource(), PROBE_TIMEOUT)) {
            assertThat(probe.status()).isEqualTo(ComponentStatus.UP);
            assertThat(probe.status()).isEqualTo(ComponentStatus.UP);
            assertThat(probe.poolMaximumSize()).isEqualTo(1);
        }
    }

    @Test
    void aRefusedConnectionIsDownAndSoIsAWrongPassword(CapturedOutput output) throws IOException {
        DataSourceProperties refused = new DataSourceProperties();
        refused.setUrl("jdbc:postgresql://127.0.0.1:" + unusedPort() + "/docassistant");
        refused.setUsername("nobody");
        refused.setPassword("SECRET-DB-PASSWORD");
        DataSourceProperties wrongPassword = healthyDataSource();
        wrongPassword.setPassword("SECRET-WRONG-PASSWORD");

        try (DbProbe refusedProbe = probe(refused, PROBE_TIMEOUT);
                DbProbe wrongProbe = probe(wrongPassword, PROBE_TIMEOUT)) {
            assertThat(refusedProbe.status()).isEqualTo(ComponentStatus.DOWN);
            assertThat(wrongProbe.status()).isEqualTo(ComponentStatus.DOWN);
        }
        assertThat(output.getAll()).doesNotContain("SECRET-DB-PASSWORD").doesNotContain("SECRET-WRONG-PASSWORD");
    }

    @Test
    void aDatabaseThatAcceptsTheConnectionAndNeverAnswersIsDownWithinTheLimit() throws IOException {
        try (ServerSocket blackHole = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            DataSourceProperties silent = new DataSourceProperties();
            silent.setUrl("jdbc:postgresql://127.0.0.1:" + blackHole.getLocalPort() + "/docassistant");
            silent.setUsername("u");
            silent.setPassword("p");
            try (DbProbe probe = probe(silent, PROBE_TIMEOUT)) {
                long begin = System.nanoTime();
                ComponentStatus status = probe.status();
                long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);

                assertThat(status).isEqualTo(ComponentStatus.DOWN);
                // The caller answers within the probe time plus its 500 ms grace (NFR1.13: 2.5 s).
                assertThat(elapsedMs)
                        .isLessThanOrEqualTo(PROBE_TIMEOUT.plusMillis(500).toMillis() + 300);
            }
        }
    }

    @Test
    void theConnectionWaitAndTheQueryLimitShareOneDeadline() {
        assertThat(DbProbe.connectionWaitMillis(Duration.ofSeconds(2))).isEqualTo(1_000);
        assertThat(DbProbe.queryTimeoutSeconds(Duration.ofSeconds(2))).isEqualTo(1);
        assertThat(DbProbe.connectionWaitMillis(Duration.ofSeconds(5))).isEqualTo(4_000);
        assertThat(DbProbe.queryTimeoutSeconds(Duration.ofSeconds(5))).isEqualTo(1);
        assertThat(DbProbe.connectionWaitMillis(Duration.ofSeconds(10))).isEqualTo(9_000);
        // Below one second the wait never drops under Hikari's 250 ms and the query keeps one whole second.
        assertThat(DbProbe.connectionWaitMillis(Duration.ofMillis(100))).isEqualTo(250);
        assertThat(DbProbe.queryTimeoutSeconds(Duration.ofMillis(100))).isEqualTo(1);
        assertThat(DbProbe.connectionWaitMillis(Duration.ofMillis(1_500))).isEqualTo(500);
        assertThat(DbProbe.queryTimeoutSeconds(Duration.ofMillis(1_500))).isEqualTo(1);
        assertThat(DbProbe.queryTimeoutSeconds(Duration.ofMillis(1_500).plusSeconds(3)))
                .isEqualTo(1);
    }

    @Test
    void closingTheProbeClosesItsPoolSoALaterCallIsDown() {
        DbProbe probe = probe(healthyDataSource(), PROBE_TIMEOUT);
        assertThat(probe.status()).isEqualTo(ComponentStatus.UP);

        probe.close();

        assertThat(probe.status()).isEqualTo(ComponentStatus.DOWN);
    }

    private static DbProbe probe(DataSourceProperties dataSource, Duration probeTimeout) {
        HealthProperties health = new HealthProperties(Duration.ofSeconds(10), probeTimeout);
        return new DbProbe(dataSource, health, new SingleFlightProbe("db", probeTimeout, System::nanoTime));
    }

    private static DataSourceProperties healthyDataSource() {
        DataSourceProperties properties = new DataSourceProperties();
        properties.setUrl(PostgresIntegrationTest.postgres().getJdbcUrl());
        properties.setUsername(PostgresIntegrationTest.postgres().getUsername());
        properties.setPassword(PostgresIntegrationTest.postgres().getPassword());
        return properties;
    }

    private static int unusedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }
}
