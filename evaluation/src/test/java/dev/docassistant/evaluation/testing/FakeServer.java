package dev.docassistant.evaluation.testing;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

/**
 * A fake service built from the JDK's own HttpServer (unit-test-instructions: no real service, no LM Studio). Every
 * request is recorded. Stalling handlers wait on a latch that {@link #close()} releases.
 */
public final class FakeServer implements AutoCloseable {

    /** One request the server received. */
    public record Seen(String method, String path, Headers headers, byte[] body) {

        public String bodyText() {
            return new String(body, StandardCharsets.UTF_8);
        }

        public String header(String name) {
            return headers.getFirst(name);
        }
    }

    private final HttpServer server;
    private final CountDownLatch released = new CountDownLatch(1);
    private final List<Seen> requests = new CopyOnWriteArrayList<>();

    private FakeServer(HttpServer server) {
        this.server = server;
    }

    public static FakeServer start(Handler handler) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            FakeServer fake = new FakeServer(server);
            server.createContext("/", exchange -> fake.dispatch(exchange, handler));
            server.setExecutor(Executors.newCachedThreadPool(runnable -> {
                Thread thread = new Thread(runnable, "fake-server");
                thread.setDaemon(true);
                return thread;
            }));
            server.start();
            return fake;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Handles one request; the server has already read and recorded it. */
    @FunctionalInterface
    public interface Handler {
        void handle(Exchange exchange) throws Exception;
    }

    /** A request in flight, with helpers to answer it. */
    public final class Exchange {
        private final HttpExchange exchange;
        private final Seen seen;

        Exchange(HttpExchange exchange, Seen seen) {
            this.exchange = exchange;
            this.seen = seen;
        }

        public Seen request() {
            return seen;
        }

        public void respond(int status, String contentType, String body) throws IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", contentType);
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            }
            exchange.close();
        }

        public void json(int status, String body) throws IOException {
            respond(status, "application/json", body);
        }

        public void header(String name, String value) {
            exchange.getResponseHeaders().set(name, value);
        }

        public void noContent() throws IOException {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        }

        public void redirect(String location) throws IOException {
            exchange.getResponseHeaders().set("Location", location);
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        }

        /** Never answers: the client's deadline must end the call. */
        public void stallBeforeHeaders() throws InterruptedException {
            released.await();
        }

        /** Sends the headers and a few bytes of a longer body, then stalls. */
        public void stallInTheMiddleOfTheBody() throws Exception {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 1000);
            OutputStream out = exchange.getResponseBody();
            out.write("{\"answered\":".getBytes(StandardCharsets.UTF_8));
            out.flush();
            released.await();
            exchange.close();
        }

        /** Announces a longer body than it sends, then drops the connection. */
        public void truncatedBody() throws IOException {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 1000);
            OutputStream out = exchange.getResponseBody();
            out.write("{\"answered\":".getBytes(StandardCharsets.UTF_8));
            out.flush();
            exchange.close();
        }

        /** A 200 whose body is longer than the client's cap. */
        public void hugeBody(int bytes) throws IOException {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                byte[] chunk = new byte[8192];
                java.util.Arrays.fill(chunk, (byte) 'a');
                int written = 0;
                while (written < bytes) {
                    out.write(chunk, 0, Math.min(chunk.length, bytes - written));
                    written += chunk.length;
                }
            } catch (IOException e) {
                // the client stopped reading at its cap; that is the point of the test
            }
            exchange.close();
        }
    }

    private void dispatch(HttpExchange exchange, Handler handler) throws IOException {
        byte[] body = exchange.getRequestBody().readAllBytes();
        Seen seen = new Seen(
                exchange.getRequestMethod(), exchange.getRequestURI().getPath(), exchange.getRequestHeaders(), body);
        requests.add(seen);
        try {
            handler.handle(new Exchange(exchange, seen));
        } catch (Exception e) {
            try {
                exchange.sendResponseHeaders(500, -1);
            } catch (IOException ignored) {
                // the response had already started
            }
            exchange.close();
        }
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public List<Seen> requests() {
        return List.copyOf(requests);
    }

    @Override
    public void close() {
        released.countDown();
        server.stop(0);
        ((java.util.concurrent.ExecutorService) server.getExecutor()).shutdownNow();
    }

    /** A minimal JSON string escape for fixture bodies. */
    public static String quote(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    /** Fixture ids that satisfy the client's id check. */
    public static String id(int n) {
        return String.format("00000000-0000-4000-8000-%012d", n);
    }

    public static Map<String, String> noHeaders() {
        return Map.of();
    }
}
