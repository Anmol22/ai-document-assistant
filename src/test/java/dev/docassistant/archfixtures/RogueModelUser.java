package dev.docassistant.archfixtures;

import org.springframework.ai.openai.OpenAiChatModel;

/** Deliberate violation used by ArchitectureTest: a model client outside the gateway. Never wired. */
public class RogueModelUser {

    private OpenAiChatModel model;

    public OpenAiChatModel model() {
        return model;
    }
}
