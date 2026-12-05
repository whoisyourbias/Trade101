package com.trade101.infra.kiwoom.websocket;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import java.time.Instant;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import tools.jackson.databind.JsonNode;

final class WebSocketTestServer implements AutoCloseable {
    final MockWebServer server = new MockWebServer();
    final BlockingQueue<String> loginRequests = new LinkedBlockingQueue<>();
    final BlockingQueue<String> requests = new LinkedBlockingQueue<>();
    final CompletableFuture<WebSocket> peer = new CompletableFuture<>();
    final CompletableFuture<Integer> peerClosing = new CompletableFuture<>();
    final CompletableFuture<Void> peerDisconnected = new CompletableFuture<>();
    final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1);
    final RecordedEvents events = new RecordedEvents();
    final KiwoomWebSocketClient client;

    WebSocketTestServer(BiConsumer<WebSocket, String> response) throws Exception {
        this(Duration.ofSeconds(2), response);
    }

    WebSocketTestServer(Duration timeout, BiConsumer<WebSocket, String> response) throws Exception {
        this(timeout, WebSocketTestServer::token, true, response);
    }

    WebSocketTestServer(Duration timeout, java.util.function.Supplier<AccessToken> tokens,
            boolean automaticLogin, BiConsumer<WebSocket, String> response) throws Exception {
        timer.setRemoveOnCancelPolicy(true);
        server.enqueue(new MockResponse().withWebSocketUpgrade(new WebSocketListener() {
            @Override
            public void onOpen(WebSocket webSocket, okhttp3.Response response) {
                peer.complete(webSocket);
            }

            @Override
            public void onMessage(WebSocket webSocket, String text) {
                if (text.contains("\"trnm\":\"LOGIN\"")) {
                    loginRequests.add(text);
                    if (automaticLogin) {
                        webSocket.send("{\"trnm\":\"LOGIN\",\"return_code\":0}");
                        return;
                    }
                } else {
                    requests.add(text);
                }
                response.accept(webSocket, text);
            }

            @Override
            public void onClosing(WebSocket webSocket, int code, String reason) {
                peerClosing.complete(code);
                webSocket.close(code, "");
            }

            @Override
            public void onClosed(WebSocket webSocket, int code, String reason) {
                peerDisconnected.complete(null);
            }

            @Override
            public void onFailure(WebSocket webSocket, Throwable error, okhttp3.Response response) {
                peerDisconnected.complete(null);
            }
        }));
        client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), uri(), tokens, timeout, events, timer);
    }

    URI uri() {
        return URI.create(server.url("/api/websocket").toString().replace("http:", "ws:"));
    }

    void connect() throws Exception {
        client.connect().toCompletableFuture().get(5, TimeUnit.SECONDS);
        peer.get(5, TimeUnit.SECONDS);
        client.authentication().toCompletableFuture().get(5, TimeUnit.SECONDS);
    }

    static AccessToken token() {
        return new AccessToken("test-access-token", Instant.now().plusSeconds(3600));
    }

    @Override
    public void close() throws Exception {
        client.close();
        if (!timer.awaitTermination(4, TimeUnit.SECONDS)) {
            timer.shutdownNow();
        }
        server.close();
    }

    static final class RecordedEvents implements KiwoomWebSocketClient.Events {
        final AtomicInteger connections = new AtomicInteger();
        final AtomicInteger authentications = new AtomicInteger();
        final BlockingQueue<JsonNode> real = new LinkedBlockingQueue<>();
        final BlockingQueue<Integer> closed = new LinkedBlockingQueue<>();
        final BlockingQueue<KiwoomWebSocketClient.Failure> failures = new LinkedBlockingQueue<>();
        final List<String> diagnostics = new CopyOnWriteArrayList<>();

        @Override
        public void connected() {
            connections.incrementAndGet();
        }

        @Override
        public void authenticated() {
            authentications.incrementAndGet();
        }

        @Override
        public void real(JsonNode message) {
            real.add(message);
        }

        @Override
        public void closed(int status) {
            closed.add(status);
        }

        @Override
        public void failed(KiwoomWebSocketClient.Failure failure) {
            diagnostics.add(failure.toString());
            failures.add(failure);
        }
    }
}
