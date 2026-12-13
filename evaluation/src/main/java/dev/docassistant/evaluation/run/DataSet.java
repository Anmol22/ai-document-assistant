package dev.docassistant.evaluation.run;

import dev.docassistant.evaluation.cases.CaseFile;
import dev.docassistant.evaluation.samples.SampleSet;

/** The committed case file and sample PDFs a run works from. */
public record DataSet(CaseFile caseFile, SampleSet samples) {

    public static DataSet committed() {
        return new DataSet(CaseFile.loadCommitted(), SampleSet.committed());
    }
}
