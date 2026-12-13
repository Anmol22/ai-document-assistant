package dev.docassistant.evaluation.samples;

import static org.assertj.core.api.Assertions.assertThat;

import dev.docassistant.evaluation.cases.CaseFile;
import dev.docassistant.evaluation.cases.EvaluationCase;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** NFR3.8 and NFR12.21: the offline data check over the real committed samples and cases. */
class SampleDataTest {

    private static final SampleSet SAMPLES = SampleSet.committed();
    private static final CaseFile CASES = CaseFile.loadCommitted();

    @Test
    void theCaseFileIsAcceptedAgainstTheCommittedSamples() {
        CASES.validate(SampleTextCheck.pageCounts(SAMPLES));

        assertThat(CASES.cases()).hasSize(25);
        assertThat(CASES.cases().stream().filter(EvaluationCase::answerable)).hasSize(20);
        assertThat(CASES.cases().stream().map(EvaluationCase::id))
                .startsWith("E01", "E02")
                .contains("E20", "U01", "U05")
                .doesNotHaveDuplicates();
    }

    @Test
    void everyFactPhraseIsProvedAgainstItsPageForAllTwentyFiveCases() {
        SampleTextCheck.check(CASES, SAMPLES);
    }

    @Test
    void thereAreThreeToFiveSamplesOfFourToTwelvePagesEach() {
        assertThat(SAMPLES.names()).hasSizeBetween(3, 5);
        SampleTextCheck.pageCounts(SAMPLES)
                .forEach((name, pages) -> assertThat(pages).as(name).isBetween(4, 12));
    }

    @Test
    void everySampleHoldsFiveAnswerableCases() {
        Map<String, Long> perSample = CASES.cases().stream()
                .filter(EvaluationCase::answerable)
                .collect(Collectors.groupingBy(EvaluationCase::expectedFileName, Collectors.counting()));

        assertThat(perSample.keySet()).containsExactlyInAnyOrderElementsOf(SampleSet.COMMITTED_NAMES);
        assertThat(perSample.values()).allMatch(count -> count == 5);
    }

    @Test
    void noTwoSamplesShareContent() throws Exception {
        Set<String> hashes = new LinkedHashSet<>();
        Set<String> pageTexts = new LinkedHashSet<>();
        for (String name : SAMPLES.names()) {
            byte[] bytes = SAMPLES.pdf(name);
            assertThat(hashes.add(HexFormat.of()
                            .formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))))
                    .as("the bytes of " + name)
                    .isTrue();
            for (String page : SampleTextCheck.pageTexts(bytes)) {
                assertThat(pageTexts.add(page)).as("a page of " + name).isTrue();
            }
        }
    }

    @Test
    void aFreshGenerationEqualsEachCommittedPdfByteForByte() {
        for (String name : SAMPLES.names()) {
            String authored = SampleSet.authoredText(name);

            assertThat(SampleGenerator.generate(authored)).as(name).isEqualTo(SAMPLES.pdf(name));
        }
    }

    @Test
    void theAuthoredTextIsPlainAsciiSoNothingThirdPartyOrHiddenIsCarried() {
        for (String name : SAMPLES.names()) {
            String authored = SampleSet.authoredText(name);

            assertThat(StandardCharsets.US_ASCII.newEncoder().canEncode(authored))
                    .as(name)
                    .isTrue();
            List<String> blocks = SampleGenerator.pageBlocks(authored);
            assertThat(blocks)
                    .hasSize(SampleTextCheck.pageTexts(SAMPLES.pdf(name)).size());
        }
    }
}
