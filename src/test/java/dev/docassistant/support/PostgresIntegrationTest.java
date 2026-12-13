package dev.docassistant.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Base for integration tests: the full application against a real {@code pgvector/pgvector}
 * container (Flyway applies the migrations) with LM Studio replaced by {@link FakeModelGateway}.
 * Needs Docker Desktop running and nothing else. The container is shared by every test class and
 * stopped by Testcontainers when the JVM exits. The settings live in {@link TestPropertySource}, so
 * a subclass can redeclare {@link SpringBootTest} (for example with a real port) and keep them.
 *
 * <p>u3: every context's {@code ingestion.upload-temp-dir} is one temporary directory created for this test JVM
 * and deleted when it exits, so uploads never land in a shared system directory. Spring caches contexts across
 * test classes, so a per-class JUnit {@code @TempDir} would be deleted under a context that is still in use.
 */
@SpringBootTest
@TestPropertySource(
        properties = {
            "gateway.chat-base-url=http://localhost:1234/v1",
            "gateway.embedding-base-url=http://localhost:1234/v1",
            "gateway.chat-model=qwen2.5-7b-instruct",
            "gateway.embedding-model=" + FakeModelGateway.MODEL_NAME,
            "security.api-key=" + PostgresIntegrationTest.API_KEY
        })
@Import(PostgresIntegrationTest.FakeGatewayConfiguration.class)
public abstract class PostgresIntegrationTest {

    public static final String API_KEY = "integration-test-key";
    public static final String PGVECTOR_IMAGE = "pgvector/pgvector:0.8.7-pg17";

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
                    DockerImageName.parse(PGVECTOR_IMAGE).asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("docassistant");

    /** The upload directory of every integration-test context in this JVM. */
    public static final Path UPLOAD_DIR = createUploadDir();

    static {
        POSTGRES.start();
    }

    /** The shared container, for tests that open their own connections (for example a fresh database). */
    public static PostgreSQLContainer postgres() {
        return POSTGRES;
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("ingestion.upload-temp-dir", UPLOAD_DIR::toString);
    }

    private static Path createUploadDir() {
        try {
            Path dir = Files.createTempDirectory("docassistant-it-uploads");
            Runtime.getRuntime().addShutdownHook(new Thread(() -> deleteRecursively(dir)));
            return dir;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void deleteRecursively(Path dir) {
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder())
                    .forEach(path -> path.toFile().delete());
        } catch (IOException | UncheckedIOException e) {
            // Best effort at JVM exit; the directory lives under the system temporary directory.
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    public static class FakeGatewayConfiguration {

        @Bean
        @Primary
        FakeModelGateway fakeModelGateway() {
            return new FakeModelGateway();
        }
    }
}
