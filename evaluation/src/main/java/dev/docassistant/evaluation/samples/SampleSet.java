package dev.docassistant.evaluation.samples;

import dev.docassistant.evaluation.cases.DataSetException;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The sample PDFs of the evaluation set, in upload order, by file name (entities.md, SampleDocument). */
public record SampleSet(Map<String, byte[]> pdfs) {

    /** The four committed samples (docs: Sample set and cases in the code generation plan). */
    public static final List<String> COMMITTED_NAMES = List.of(
            "community-garden-handbook.pdf",
            "home-energy-guide.pdf",
            "library-visitor-guide.pdf",
            "trail-safety-notes.pdf");

    public SampleSet {
        pdfs = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(pdfs));
    }

    /** Reads the committed samples from the class path. */
    public static SampleSet committed() {
        Map<String, byte[]> map = new LinkedHashMap<>();
        for (String name : COMMITTED_NAMES) {
            map.put(name, read("/samples/" + name));
        }
        return new SampleSet(map);
    }

    /** The authored text beside a committed sample, for review and regeneration. */
    public static String authoredText(String pdfFileName) {
        String base = pdfFileName.substring(0, pdfFileName.length() - ".pdf".length());
        return new String(read("/samples/" + base + ".txt"), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static byte[] read(String location) {
        try (InputStream in = SampleSet.class.getResourceAsStream(location)) {
            if (in == null) {
                throw new DataSetException("the committed file " + location + " is missing");
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new DataSetException("the committed file " + location + " could not be read");
        }
    }

    public List<String> names() {
        return List.copyOf(pdfs.keySet());
    }

    public byte[] pdf(String fileName) {
        return pdfs.get(fileName);
    }
}
