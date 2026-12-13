package dev.docassistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.docassistant.support.PostgresIntegrationTest;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.ValidateResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Migration V2 on a fresh database in the shared pgvector container (NFR5.3, NFR5.8, NFR7.9): the partial
 * unique index on active content hashes, the list index and {@code chunk_count}, plus the rollback case of an
 * image that only knows V1.
 */
class MigrationIT {

    private static final String HASH = "c".repeat(64);

    private String url;
    private String user;
    private String password;

    @BeforeEach
    void freshDatabase() throws SQLException {
        PostgreSQLContainer postgres = PostgresIntegrationTest.postgres();
        user = postgres.getUsername();
        password = postgres.getPassword();
        String database =
                "migration_" + UUID.randomUUID().toString().replace("-", "").toLowerCase(Locale.ROOT);
        try (Connection admin = DriverManager.getConnection(postgres.getJdbcUrl(), user, password);
                Statement statement = admin.createStatement()) {
            statement.execute("CREATE DATABASE " + database);
        }
        url = postgres.getJdbcUrl().replace("/" + postgres.getDatabaseName(), "/" + database);
    }

    @Test
    void v1AndV2ApplyToAnEmptyDatabaseAndTheHashIndexIsUniqueAndPartial() throws SQLException {
        assertThat(flyway("classpath:db/migration").migrate().migrationsExecuted)
                .isEqualTo(2);

        try (Connection connection = connect()) {
            String hashIndex = indexDefinition(connection, "documents_active_hash_uq");
            assertThat(hashIndex)
                    .contains("UNIQUE")
                    .contains("(content_hash)")
                    .contains("WHERE")
                    .contains("pending")
                    .contains("processing")
                    .contains("ready")
                    .doesNotContain("failed");
            assertThat(indexDefinition(connection, "documents_uploaded_at_idx"))
                    .contains("uploaded_at DESC")
                    .contains("id");
            try (ResultSet column = connection.getMetaData().getColumns(null, "public", "documents", "chunk_count")) {
                assertThat(column.next()).isTrue();
                assertThat(column.getString("TYPE_NAME")).isEqualTo("int4");
                assertThat(column.getString("IS_NULLABLE")).isEqualTo("YES");
            }
        }
    }

    @Test
    void twoActiveRowsWithTheSameHashFailWithUniqueViolation() throws SQLException {
        flyway("classpath:db/migration").migrate();

        try (Connection connection = connect()) {
            insert(connection, "ready", null);
            assertThatThrownBy(() -> insert(connection, "pending", null))
                    .isInstanceOfSatisfying(
                            SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23505"))
                    .hasMessageContaining("documents_active_hash_uq");
            assertThatThrownBy(() -> insert(connection, "processing", null))
                    .isInstanceOfSatisfying(
                            SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23505"));
        }
    }

    @Test
    void failedRowsDoNotHoldTheHash() throws SQLException {
        flyway("classpath:db/migration").migrate();

        try (Connection connection = connect()) {
            insert(connection, "failed", "UNREADABLE_PDF");
            insert(connection, "failed", "INTERRUPTED");
            insert(connection, "ready", null);

            assertThat(count(connection)).isEqualTo(3);
        }
    }

    /** Rollback: the previous image carries only V1; Flyway's default ignores the newer applied V2 ("*:future"). */
    @Test
    void anImageWithOnlyV1ValidatesAgainstADatabaseWhereV2IsApplied(@TempDir Path v1Only) throws IOException {
        flyway("classpath:db/migration").migrate();
        try (InputStream v1 = MigrationIT.class.getResourceAsStream("/db/migration/V1__baseline.sql")) {
            assertThat(v1).isNotNull();
            Files.copy(v1, v1Only.resolve("V1__baseline.sql"));
        }

        Flyway previous = flyway("filesystem:" + v1Only.toAbsolutePath());
        ValidateResult result = previous.validateWithResult();

        assertThat(result.validationSuccessful).isTrue();
        assertThat(previous.migrate().migrationsExecuted).isZero();
    }

    private Flyway flyway(String location) {
        return Flyway.configure()
                .dataSource(url, user, password)
                .locations(location)
                .load();
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(url, user, password);
    }

    private static String indexDefinition(Connection connection, String name) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT indexdef FROM pg_indexes WHERE indexname = ?")) {
            statement.setString(1, name);
            try (ResultSet rs = statement.executeQuery()) {
                assertThat(rs.next()).as("index %s exists", name).isTrue();
                return rs.getString(1);
            }
        }
    }

    private static void insert(Connection connection, String status, String reason) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO documents (id, file_name, content_hash, size_bytes, status, failure_reason,
                                       uploaded_at, updated_at)
                VALUES (?, 'm.pdf', ?, 10, ?, ?, ?, ?)
                """)) {
            Timestamp now = Timestamp.from(Instant.now());
            statement.setObject(1, UUID.randomUUID());
            statement.setString(2, HASH);
            statement.setString(3, status);
            statement.setString(4, reason);
            statement.setTimestamp(5, now);
            statement.setTimestamp(6, now);
            statement.executeUpdate();
        }
    }

    private static int count(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
                ResultSet rs = statement.executeQuery("SELECT count(*) FROM documents")) {
            rs.next();
            return rs.getInt(1);
        }
    }
}
