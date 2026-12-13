package dev.docassistant;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * BR16.7, NFR7.16: the default deployment publishes the service port on the local machine only, and the
 * database publishes no port. Parses {@code docker-compose.yml} (short and long {@code ports} syntax); the same
 * checker is run on rogue files to prove it fails when it should.
 */
class ComposeFileTest {

    private static final String LOCAL_MAPPING = "127.0.0.1:8080->8080";

    @Test
    void theAppPublishesExactlyTheLocalMappingAndTheDatabasePublishesNothing() throws IOException {
        String compose = Files.readString(Path.of("docker-compose.yml"));

        assertThat(problems(compose)).isEmpty();
        assertThat(publishedPorts(services(compose), "app")).containsExactly(LOCAL_MAPPING);
        assertThat(publishedPorts(services(compose), "db")).isEmpty();
    }

    @Test
    void anAddressOfAllInterfacesFails() {
        assertThat(problems(compose("      - \"0.0.0.0:8080:8080\"", ""))).isNotEmpty();
    }

    @Test
    void anUnprefixedMappingFails() {
        assertThat(problems(compose("      - \"8080:8080\"", ""))).isNotEmpty();
        assertThat(problems(compose("      - 8080:8080", ""))).isNotEmpty();
    }

    @Test
    void anExtraPublishedPortFails() {
        assertThat(problems(compose("      - \"127.0.0.1:8080:8080\"\n      - \"127.0.0.1:9090:9090\"", "")))
                .isNotEmpty();
    }

    @Test
    void aPublishedDatabasePortFails() {
        assertThat(problems(compose("      - \"127.0.0.1:8080:8080\"", "    ports:\n      - \"127.0.0.1:5432:5432\"")))
                .anyMatch(problem -> problem.contains("db"));
    }

    @Test
    void theLongSyntaxIsUnderstoodBothWays() {
        String good = compose(
                "      - target: 8080\n        published: 8080\n        host_ip: 127.0.0.1\n        protocol: tcp", "");
        String noAddress = compose("      - target: 8080\n        published: 8080\n        protocol: tcp", "");
        String allInterfaces =
                compose("      - target: 8080\n        published: \"8080\"\n        host_ip: 0.0.0.0", "");

        assertThat(problems(good)).isEmpty();
        assertThat(problems(noAddress)).isNotEmpty();
        assertThat(problems(allInterfaces)).isNotEmpty();
    }

    @Test
    void aServiceThatIsMissingFails() {
        assertThat(problems("services:\n  db:\n    image: x\n")).anyMatch(problem -> problem.contains("app"));
    }

    private static String compose(String appPorts, String dbPorts) {
        return "services:\n  db:\n    image: x\n" + dbPorts + "\n  app:\n    build: .\n    ports:\n" + appPorts + "\n";
    }

    /** Everything wrong with the compose text, or an empty list. */
    private static List<String> problems(String compose) {
        List<String> problems = new ArrayList<>();
        Map<String, Object> services = services(compose);
        if (!services.containsKey("app")) {
            problems.add("service app is missing");
            return problems;
        }
        List<String> app = publishedPorts(services, "app");
        if (!app.equals(List.of(LOCAL_MAPPING))) {
            problems.add("app must publish exactly " + LOCAL_MAPPING + " but publishes " + app);
        }
        if (!publishedPorts(services, "db").isEmpty()) {
            problems.add("db must publish no port");
        }
        return problems;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> services(String compose) {
        Map<String, Object> root = new Yaml().load(compose);
        return (Map<String, Object>) root.get("services");
    }

    /** Each published port as {@code host_ip:published->target}, with {@code *} for a missing address. */
    @SuppressWarnings("unchecked")
    private static List<String> publishedPorts(Map<String, Object> services, String name) {
        Map<String, Object> service = (Map<String, Object>) services.get(name);
        Object ports = service == null ? null : service.get("ports");
        List<String> published = new ArrayList<>();
        if (!(ports instanceof List<?> list)) {
            return published;
        }
        for (Object port : list) {
            if (port instanceof Map<?, ?> longSyntax) {
                Object address = longSyntax.get("host_ip");
                published.add((address == null ? "*" : address) + ":" + longSyntax.get("published") + "->"
                        + longSyntax.get("target"));
            } else {
                published.add(shortSyntax(String.valueOf(port)));
            }
        }
        return published;
    }

    /** {@code [ip:]published:target[/proto]} to the same normal form as the long syntax. */
    private static String shortSyntax(String text) {
        String withoutProtocol = text.contains("/") ? text.substring(0, text.indexOf('/')) : text;
        String[] parts = withoutProtocol.split(":");
        return switch (parts.length) {
            case 3 -> parts[0] + ":" + parts[1] + "->" + parts[2];
            case 2 -> "*:" + parts[0] + "->" + parts[1];
            default -> "*:" + parts[0] + "->" + parts[0];
        };
    }
}
