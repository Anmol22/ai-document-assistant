package dev.docassistant.archfixtures;

import java.io.IOException;
import java.net.URI;
import java.net.URLConnection;

/** Deliberate violation used by ArchitectureTest: a raw URL connection outside the gateway. Never wired. */
public class RogueUrlOpener {

    public URLConnection open() throws IOException {
        return URI.create("http://example.invalid").toURL().openConnection();
    }
}
