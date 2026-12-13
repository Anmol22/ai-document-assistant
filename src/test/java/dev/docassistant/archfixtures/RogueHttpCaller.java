package dev.docassistant.archfixtures;

import org.springframework.web.client.RestClient;

/** Deliberate violation used by ArchitectureTest: an HTTP client outside the gateway. Never wired. */
public class RogueHttpCaller {

    public RestClient client() {
        return RestClient.create();
    }
}
