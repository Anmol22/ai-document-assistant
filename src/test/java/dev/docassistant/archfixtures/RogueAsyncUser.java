package dev.docassistant.archfixtures;

import jakarta.servlet.AsyncContext;
import org.springframework.scheduling.annotation.Async;
import org.springframework.web.context.request.async.DeferredResult;

/**
 * Deliberate violation used by ArchitectureTest: request handling moved to another thread, which would drop the
 * request ID from the logging context. Never wired.
 */
public class RogueAsyncUser {

    @Async
    public void runLater() {}

    public DeferredResult<String> deferred() {
        return new DeferredResult<>();
    }

    public AsyncContext context(jakarta.servlet.http.HttpServletRequest request) {
        return request.startAsync();
    }
}
