package dev.docassistant.evaluation.report;

import dev.docassistant.evaluation.library.CleanupSummary;
import dev.docassistant.evaluation.scoring.CaseResult;
import dev.docassistant.evaluation.scoring.LatencySummary;
import dev.docassistant.evaluation.scoring.Verdict;
import java.util.List;
import java.util.Map;

/**
 * Everything the printed report shows, and nothing else: results, the sample file name of each document id, the speed
 * figures, the verdict and the cleanup note. It has no field that could hold a question, an answer or an excerpt.
 */
public record Report(
        List<CaseResult> results,
        Map<String, String> fileNamesById,
        LatencySummary latency,
        Verdict verdict,
        CleanupSummary cleanup) {

    public Report {
        results = List.copyOf(results);
        fileNamesById = Map.copyOf(fileNamesById);
    }
}
