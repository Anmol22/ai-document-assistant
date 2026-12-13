package dev.docassistant.operations.archfixtures;

import dev.docassistant.gateway.ModelUnavailableException;

/**
 * Deliberate violation used by ArchitectureTest: an {@code operations} class that reaches into the gateway
 * package for something other than {@code ModelGateway}. Never wired.
 */
public class RogueGatewayInternals {

    public Class<?> failureType() {
        return ModelUnavailableException.class;
    }
}
