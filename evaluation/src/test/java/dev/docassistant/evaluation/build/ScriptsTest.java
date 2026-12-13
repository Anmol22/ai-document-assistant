package dev.docassistant.evaluation.build;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Text checks on the run scripts (NFR7.19, NFR7.20, AC5.3.3): the key travels by environment, never by argument. */
class ScriptsTest {

    private static final Path ROOT =
            Path.of(System.getProperty("module.basedir")).getParent();
    private static final Pattern OUTPUT_COMMAND =
            Pattern.compile("^\\s*(Write-Host|Write-Output|Write-Error|echo|printf)\\b");

    private static List<String> lines(String relative) throws IOException {
        return Files.readAllLines(ROOT.resolve(relative));
    }

    private static String text(String relative) throws IOException {
        return Files.readString(ROOT.resolve(relative));
    }

    @Test
    void theWindowsScriptPassesTheKeyByEnvironmentAndNeverPrintsIt() throws IOException {
        List<String> lines = lines("scripts/evaluate.ps1");

        assertThat(lines).anyMatch(line -> line.strip().equals("$env:API_KEY = $apiKey"));
        assertThat(lines.stream().filter(line -> OUTPUT_COMMAND.matcher(line).find()))
                .noneMatch(line -> line.contains("$apiKey") || line.contains("$env:API_KEY"));
        assertThat(lines.stream().filter(line -> line.contains("-jar")))
                .containsExactly("& $java -jar $jar")
                .noneMatch(line -> line.contains("apiKey") || line.contains("API_KEY"));
        assertThat(text("scripts/evaluate.ps1"))
                .doesNotContainPattern("(?i)\\s-ApiKey\\b")
                .doesNotContain("--api-key");
    }

    @Test
    void theShellScriptPassesTheKeyByEnvironmentAndNeverPrintsIt() throws IOException {
        List<String> lines = lines("scripts/evaluate.sh");

        assertThat(lines).anyMatch(line -> line.strip().equals("export API_KEY"));
        assertThat(lines.stream().filter(line -> OUTPUT_COMMAND.matcher(line).find()))
                .noneMatch(line -> line.contains("$API_KEY") || line.contains("${API_KEY"));
        assertThat(lines.stream().filter(line -> line.contains("-jar")))
                .containsExactly("exec \"$JAVA\" -jar \"$JAR\"");
        assertThat(text("scripts/evaluate.sh")).doesNotContain("--api-key").doesNotContain("set -x");
    }

    @Test
    void bothScriptsBuildWithPackageAndSkipTestsNeverVerify() throws IOException {
        for (String script : List.of("scripts/evaluate.ps1", "scripts/evaluate.sh")) {
            List<String> build = lines(script).stream()
                    .filter(line -> line.contains("evaluation") && line.contains("pom.xml") && line.contains("-q"))
                    .toList();

            assertThat(build).as(script).hasSize(1);
            assertThat(build.get(0)).contains("-DskipTests").contains("package").doesNotContain("verify");
        }
    }

    @Test
    void bothScriptsExitWithTheProgramsStatusAndNeedOnlyTheKeyAsInput() throws IOException {
        assertThat(lines("scripts/evaluate.ps1")).anyMatch(line -> line.strip().equals("exit $LASTEXITCODE"));
        assertThat(text("scripts/evaluate.sh")).contains("exec \"$JAVA\"");
        assertThat(text("scripts/evaluate.ps1")).contains("API_KEY is not set");
        assertThat(text("scripts/evaluate.sh")).contains("API_KEY is not set");
    }

    @Test
    void theUnitCheckpointScriptRunsTheModuleVerifyBeforeTheDockerSteps() throws IOException {
        String script = text("scripts/verify-unit.ps1");

        int rootVerify = script.indexOf("& (Join-Path $root 'mvnw.cmd') verify");
        int moduleVerify = script.indexOf("evaluation\\pom.xml') verify");
        int docker = script.indexOf("\ndocker compose up -d --build");

        assertThat(rootVerify).isNotNegative();
        assertThat(moduleVerify).isGreaterThan(rootVerify);
        assertThat(docker).isGreaterThan(moduleVerify);
        assertThat(script).contains("Fail \"the evaluation module's verify exited with $LASTEXITCODE\"");
    }

    @Test
    void theExampleEnvironmentFileDocumentsTheThreeEvaluationSettingsAsComments() throws IOException {
        String example = text(".env.example");

        assertThat(example)
                .contains("# BASE_URL=http://127.0.0.1:8080")
                .contains("# READY_TIMEOUT=600")
                .contains("# QUESTION_TIMEOUT=90");
    }
}
