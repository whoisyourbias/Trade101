package com.trade101.infra.kiwoom.support;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;

public final class KiwoomStubServer implements AutoCloseable {
    public record Request(String method, String path, Headers headers, String body, long receivedAtNanos) {}
    @FunctionalInterface
    public interface StreamingBody {
        void write(OutputStream output) throws IOException, InterruptedException;
    }

    private record Reply(int status, String body, Duration delay, Map<String, String> headers,
                         Runnable beforeBody, StreamingBody streamingBody) {}

    private final HttpServer server;
    private final LongSupplier clock;
    private final ExecutorService workers = Executors.newCachedThreadPool();
    private final Queue<Reply> replies = new ConcurrentLinkedQueue<>();
    private final Queue<Request> received = new ConcurrentLinkedQueue<>();

    public KiwoomStubServer() throws IOException {
        this(System::nanoTime);
    }

    public KiwoomStubServer(LongSupplier clock) throws IOException {
        this.clock = clock;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::serve);
        server.setExecutor(workers);
        server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void enqueue(int status, String body, Duration delay) {
        replies.add(new Reply(status, body, delay, Map.of(), () -> {}, null));
    }

    public void enqueue(int status, String body, Map<String, String> headers) {
        replies.add(new Reply(status, body, Duration.ZERO, headers, () -> {}, null));
    }

    public void enqueue(int status, String body, Runnable beforeBody) {
        replies.add(new Reply(status, body, Duration.ZERO, Map.of(), beforeBody, null));
    }

    public void enqueueStreaming(StreamingBody body) {
        replies.add(new Reply(200, "", Duration.ZERO, Map.of(), () -> {}, body));
    }

    public List<Request> requests() {
        return List.copyOf(received);
    }

    private void serve(HttpExchange exchange) throws IOException {
        try (exchange) {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Reply reply;
            synchronized (received) {
                received.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                        exchange.getRequestHeaders(), body, clock.getAsLong()));
                reply = replies.poll();
            }
            if (reply == null) {
                exchange.sendResponseHeaders(500, -1);
                return;
            }
            reply.headers().forEach(exchange.getResponseHeaders()::set);
            Thread.sleep(reply.delay().toMillis());
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            if (reply.streamingBody() != null) {
                exchange.sendResponseHeaders(reply.status(), 0);
                reply.streamingBody().write(exchange.getResponseBody());
                return;
            }
            byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(reply.status(), bytes.length);
            reply.beforeBody().run();
            exchange.getResponseBody().write(bytes);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        server.stop(0);
        workers.shutdownNow();
    }
}
