package dev.docassistant.evaluation.build;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** BR25.1, BR25.2, NFR2.7, NFR7.20: the module's place outside the service build, and its shape. */
class BuildSeparationTest {

    private static final Path MODULE = Path.of(System.getProperty("module.basedir"));
    private static final Path ROOT = MODULE.getParent();
    private static final Path MAIN_SOURCES = MODULE.resolve("src/main/java");

    private static final Pattern IMPORT = Pattern.compile("^\\s*import\\s+(static\\s+)?([\\w.]+)", Pattern.MULTILINE);

    /** Prefixes of HTTP, AI and cloud clients that must never appear in the module's main code. */
    private static final List<String> FORBIDDEN_IMPORTS = List.of(
            "org.springframework.",
            "org.apache.http.",
            "org.apache.hc.",
            "okhttp3.",
            "retrofit2.",
            "feign.",
            "io.netty.",
            "com.openai.",
            "ai.djl.",
            "dev.langchain4j.",
            "com.amazonaws.",
            "software.amazon.",
            "com.azure.",
            "com.google.cloud.",
            "java.net.http.WebSocket");

    /** Types that open a connection; only the client package may use them (NFR2.7). */
    private static final List<String> CONNECTION_IMPORTS = List.of(
            "java.net.http.",
            "java.net.Socket",
            "java.net.ServerSocket",
            "java.net.URL",
            "java.net.URLConnection",
            "java.net.HttpURLConnection",
            "java.net.DatagramSocket",
            "java.nio.channels.SocketChannel",
            "javax.net.");

    private static String read(Path path) throws IOException {
        return Files.readString(path);
    }

    private static List<Path> mainJavaFiles() throws IOException {
        try (Stream<Path> files = Files.walk(MAIN_SOURCES)) {
            return files.filter(p -> p.toString().endsWith(".java")).toList();
        }
    }

    private static List<String> importsOf(Path file) throws IOException {
        List<String> imports = new ArrayList<>();
        Matcher matcher = IMPORT.matcher(read(file));
        while (matcher.find()) {
            imports.add(matcher.group(2));
        }
        return imports;
    }

    @Test
    void theRootPomListsNoModulesAndNeverMentionsTheEvaluationProject() throws IOException {
        String rootPom = read(ROOT.resolve("pom.xml"));

        assertThat(rootPom).doesNotContain("<modules>").doesNotContain("<module>");
        assertThat(rootPom).doesNotContain("evaluation");
    }

    @Test
    void theDockerfileCopiesOnlyTheServiceBuildInputs() throws IOException {
        Set<String> sources = new TreeSet<>();
        for (String line : read(ROOT.resolve("Dockerfile")).split("\\R")) {
            String text = line.strip();
            if (text.startsWith("COPY ") && !text.contains("--from")) {
                List<String> parts = List.of(text.substring(5).strip().split("\\s+"));
                sources.addAll(parts.subList(0, parts.size() - 1));
            }
        }

        assertThat(sources).containsExactlyInAnyOrder(".mvn/", "mvnw", "pom.xml", "src/");
    }

    @Test
    void theDockerIgnoreFileListsTheEvaluationFolder() throws IOException {
        assertThat(read(ROOT.resolve(".dockerignore")).lines().map(String::strip))
                .contains("evaluation/");
    }

    @Test
    void noMainClassImportsAnHttpAiOrCloudClientOtherThanTheJdkClient() throws IOException {
        for (Path file : mainJavaFiles()) {
            assertThat(importsOf(file))
                    .as(MAIN_SOURCES.relativize(file).toString())
                    .noneMatch(name -> FORBIDDEN_IMPORTS.stream().anyMatch(name::startsWith));
        }
    }

    @Test
    void theModulePomDeclaresOnlyJacksonPdfboxJunitAndAssertj() throws IOException {
        String pom = read(MODULE.resolve("pom.xml"));
        String dependencies = pom.substring(pom.indexOf("</dependencyManagement>"), pom.indexOf("<build>"));
        Matcher matcher = Pattern.compile("<artifactId>([^<]+)</artifactId>").matcher(dependencies);
        List<String> artifacts = new ArrayList<>();
        while (matcher.find()) {
            artifacts.add(matcher.group(1));
        }

        assertThat(artifacts).containsExactlyInAnyOrder("jackson-databind", "pdfbox", "junit-jupiter", "assertj-core");
    }

    @Test
    void onlyTheClientPackageUsesConnectionTypes() throws IOException {
        List<Path> usingConnections = new ArrayList<>();
        for (Path file : mainJavaFiles()) {
            if (importsOf(file).stream()
                    .anyMatch(name -> CONNECTION_IMPORTS.stream().anyMatch(name::startsWith))) {
                usingConnections.add(file);
            }
        }

        assertThat(usingConnections).isNotEmpty();
        assertThat(usingConnections)
                .allMatch(file -> file.toString().replace('\\', '/').contains("/evaluation/client/"));
    }

    @Test
    void noClassImportsAServiceClass() throws IOException {
        for (Path file : mainJavaFiles()) {
            assertThat(importsOf(file))
                    .as(MAIN_SOURCES.relativize(file).toString())
                    .noneMatch(name ->
                            name.startsWith("dev.docassistant.") && !name.startsWith("dev.docassistant.evaluation."));
        }
    }

    @Test
    void theModuleHasItsOwnPomAndTheRootBuildDoesNotNeedIt() {
        assertThat(MODULE.resolve("pom.xml")).exists();
        assertThat(ROOT.resolve("pom.xml")).exists();
        assertThat(MODULE.getFileName().toString()).isEqualTo("evaluation");
    }
}
