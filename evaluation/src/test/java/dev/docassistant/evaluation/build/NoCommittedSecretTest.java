package dev.docassistant.evaluation.build;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** NFR7.20: no key, and nothing shaped like one, in the module's committed files or the run scripts. */
class NoCommittedSecretTest {

    private static final Path MODULE = Path.of(System.getProperty("module.basedir"));
    private static final Path ROOT = MODULE.getParent();

    private static final Pattern ASSIGNMENT = Pattern.compile("API_KEY\\s*=\\s*(\\S+)");
    /** A provider-style key, or a long run of key characters holding both a letter and a digit. */
    private static final Pattern KEY_SHAPED = Pattern.compile("\\b(?:sk|pk|key)-[A-Za-z0-9]{16,}\\b"
            + "|(?=[A-Za-z0-9+/_-]*[A-Za-z])(?=[A-Za-z0-9+/_-]*[0-9])[A-Za-z0-9+/_-]{40,}");

    /** What may follow {@code API_KEY=}: a variable reference or an obvious placeholder, never a value. */
    private static boolean isPlaceholder(String value) {
        String text = value.replaceAll("^[\"']+", "");
        return text.startsWith("$") || text.startsWith("change-me") || text.startsWith("<") || text.isEmpty();
    }

    static List<String> findings(Path file) throws IOException {
        List<String> found = new ArrayList<>();
        String text = Files.readString(file);
        Matcher assignment = ASSIGNMENT.matcher(text);
        while (assignment.find()) {
            if (!isPlaceholder(assignment.group(1))) {
                found.add("a value after API_KEY=");
            }
        }
        if (KEY_SHAPED.matcher(text).find()) {
            found.add("a key-shaped literal");
        }
        return found;
    }

    private static List<Path> committedFiles() throws IOException {
        List<Path> files = new ArrayList<>();
        files.add(MODULE.resolve("pom.xml"));
        for (String sub : List.of("src/main/java", "src/main/resources")) {
            try (Stream<Path> walk = Files.walk(MODULE.resolve(sub))) {
                walk.filter(Files::isRegularFile)
                        .filter(p -> !p.toString().endsWith(".pdf"))
                        .forEach(files::add);
            }
        }
        files.add(ROOT.resolve("scripts/evaluate.ps1"));
        files.add(ROOT.resolve("scripts/evaluate.sh"));
        return files;
    }

    @Test
    void noCommittedModuleFileOrRunScriptHoldsAKeyOrAKeyShapedLiteral() throws IOException {
        List<Path> files = committedFiles();

        assertThat(files).hasSizeGreaterThan(30);
        for (Path file : files) {
            assertThat(findings(file)).as(ROOT.relativize(file).toString()).isEmpty();
        }
    }

    @Test
    void theScannerFlagsARealLookingAssignmentAndALongToken(@TempDir Path folder) throws IOException {
        Path assignment = Files.writeString(folder.resolve("a.txt"), "API_KEY=abc123def456\n");
        Path quoted = Files.writeString(folder.resolve("b.txt"), "API_KEY = \"hunter2hunter2\"\n");
        Path token = Files.writeString(folder.resolve("c.txt"), "x = sk-ABCDEFGHIJKLMNOPQRSTUVWX\n");
        Path longToken = Files.writeString(folder.resolve("d.txt"), "x = " + "a1B2".repeat(12) + "\n");

        assertThat(findings(assignment)).containsExactly("a value after API_KEY=");
        assertThat(findings(quoted)).containsExactly("a value after API_KEY=");
        assertThat(findings(token)).containsExactly("a key-shaped literal");
        assertThat(findings(longToken)).containsExactly("a key-shaped literal");
    }

    @Test
    void theScannerAcceptsPlaceholdersAndVariableReferences(@TempDir Path folder) throws IOException {
        Path placeholder = Files.writeString(folder.resolve("a.txt"), "API_KEY=change-me-to-a-long-random-value\n");
        Path reference =
                Files.writeString(folder.resolve("b.ps1"), "$env:API_KEY = $apiKey\nAPI_KEY=\"$(sed -n p)\"\n");

        assertThat(findings(placeholder)).isEmpty();
        assertThat(findings(reference)).isEmpty();
    }
}
