package dev.docassistant.evaluation.samples;

import dev.docassistant.evaluation.cases.CaseFile;
import dev.docassistant.evaluation.cases.DataSetException;
import dev.docassistant.evaluation.cases.EvaluationCase;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

/**
 * Proves every case's fact phrase against the sample's own page text, before the service is called (BR20.3). Text is
 * compared case-sensitively after whitespace and line breaks collapse to single spaces and soft hyphens are removed.
 */
public final class SampleTextCheck {

    private SampleTextCheck() {}

    /** Collapses whitespace to single spaces and removes soft hyphens; case is kept. */
    public static String normalise(String text) {
        return text.replace("­", "").replaceAll("[\\s\\p{Z}]+", " ").trim();
    }

    /** The normalised text of every page of a PDF, in page order. */
    public static List<String> pageTexts(byte[] pdf) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDFTextStripper stripper = new PDFTextStripper();
            List<String> pages = new ArrayList<>();
            for (int page = 1; page <= document.getNumberOfPages(); page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                pages.add(normalise(stripper.getText(document)));
            }
            return pages;
        } catch (IOException e) {
            throw new DataSetException("a sample PDF could not be read");
        }
    }

    /** The page count of every sample, by file name. */
    public static Map<String, Integer> pageCounts(SampleSet samples) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String name : samples.names()) {
            counts.put(name, pageTexts(samples.pdf(name)).size());
        }
        return counts;
    }

    /**
     * Checks every case. An answerable case's phrase must be on its expected page of its expected sample and on no
     * other page of any sample; an unanswerable case's phrase must be on no page of any sample.
     */
    public static void check(CaseFile caseFile, SampleSet samples) {
        Map<String, List<String>> pagesBySample = new LinkedHashMap<>();
        for (String name : samples.names()) {
            pagesBySample.put(name, pageTexts(samples.pdf(name)));
        }
        for (EvaluationCase c : caseFile.cases()) {
            String phrase = normalise(c.factPhrase());
            boolean foundExpected = false;
            for (Map.Entry<String, List<String>> sample : pagesBySample.entrySet()) {
                List<String> pages = sample.getValue();
                for (int i = 0; i < pages.size(); i++) {
                    if (!pages.get(i).contains(phrase)) {
                        continue;
                    }
                    int page = i + 1;
                    boolean isExpected =
                            c.answerable() && sample.getKey().equals(c.expectedFileName()) && page == c.expectedPage();
                    if (isExpected) {
                        foundExpected = true;
                    } else if (c.answerable()) {
                        throw new DataSetException("case " + c.id() + ": the fact phrase is also on page " + page
                                + " of " + sample.getKey());
                    } else {
                        throw new DataSetException("case " + c.id()
                                + ": the fact phrase of an unanswerable case is on page " + page + " of "
                                + sample.getKey());
                    }
                }
            }
            if (c.answerable() && !foundExpected) {
                throw new DataSetException("case " + c.id() + ": the fact phrase is not on page " + c.expectedPage()
                        + " of " + c.expectedFileName());
            }
        }
    }
}
