package com.trade101.infra.kiwoom.websocket;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.*;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * HttpClient의 수명은 호출자가 관리한다.
 * 콜백에서 이 클라이언트의 완료 결과를 동기 대기하면 수신 처리가 멈출 수 있다.
 */
public final class KiwoomWebSocketClient implements AutoCloseable {
    public interface Events {
        default void connected() {}
        default void authenticated() {}
        default void real(JsonNode message) {}
        default void closed(int status) {}
        default void failed(Failure failure) {}
    }

    public static final class Failure extends RuntimeException {
        private Failure(String message) { super(message); }
    }

    private final HttpClient http;
    private final URI endpoint;
    private final Supplier<String> token;
    private final Duration timeout;
    private final KiwoomWebSocketProtocol protocol;
    private final Events events;
    private final JsonMapper mapper = new JsonMapper();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "kiwoom-websocket-timeout");
        t.setDaemon(true);
        return t;
    });
    private final CompletableFuture<Void> connected = new CompletableFuture<>();
    private final CompletableFuture<Void> authenticated = new CompletableFuture<>();
    private WebSocket socket;
    private CompletableFuture<WebSocket> handshake;
    private CompletableFuture<Void> pending;
    private String operation;
    private ScheduledFuture<?> deadline;
    private CompletableFuture<?> sends = CompletableFuture.completedFuture(null);
    private boolean started;
    private boolean ended;
    private boolean ready;
    private boolean closing;

    public KiwoomWebSocketClient(HttpClient http, URI endpoint, Supplier<String> token,
            Duration timeout, KiwoomWebSocketProtocol protocol, Events events) {
        this.http = Objects.requireNonNull(http);
        this.endpoint = Objects.requireNonNull(endpoint);
        this.token = Objects.requireNonNull(token);
        this.timeout = Objects.requireNonNull(timeout);
        this.protocol = Objects.requireNonNull(protocol);
        this.events = Objects.requireNonNull(events);
        if (timeout.isZero() || timeout.isNegative()) throw new IllegalArgumentException("Positive timeout required");
    }

    public synchronized CompletionStage<Void> connect() {
        if (started || ended) return CompletableFuture.failedFuture(new Failure("Connection unavailable"));
        started = true;
        arm("Connection timed out");
        try {
            handshake = http.newWebSocketBuilder().connectTimeout(timeout).buildAsync(endpoint, new Receiver());
            handshake.whenComplete((ws, error) -> {
                if (error != null) fail("Connection failed");
                else synchronized (KiwoomWebSocketClient.this) {
                    if (ended) ws.abort();
                }
            });
        } catch (Exception ignored) { fail("Connection failed"); }
        return connected.minimalCompletionStage();
    }

    public CompletionStage<Void> authentication() { return authenticated.minimalCompletionStage(); }

    public CompletionStage<Void> register(String group, String refresh, List<String> items, List<String> types) {
        return subscription("REG", group, refresh, items, types);
    }

    public CompletionStage<Void> remove(String group, List<String> items, List<String> types) {
        return subscription("REMOVE", group, "1", items, types);
    }

    private synchronized CompletionStage<Void> subscription(String op, String group, String refresh,
            List<String> items, List<String> types) {
        if (ended || !ready || pending != null)
            return CompletableFuture.failedFuture(new Failure("Request unavailable"));
        if (group == null || group.isBlank() || group.length() > 4
                || !List.of("0", "1").contains(refresh) || items == null || types == null
                || types.isEmpty() || items.stream().anyMatch(Objects::isNull)
                || types.stream().anyMatch(t -> t == null || t.length() != 2))
            return CompletableFuture.failedFuture(new Failure("Invalid subscription"));
        var body = mapper.createObjectNode().put("trnm", op).put("grp_no", group).put("refresh", refresh);
        var data = body.putArray("data").addObject();
        var itemArray = data.putArray("item");
        items.forEach(itemArray::add);
        var typeArray = data.putArray("type");
        types.forEach(typeArray::add);
        operation = op;
        pending = new CompletableFuture<>();
        var result = pending;
        arm("Response timed out");
        send(body.toString());
        return result.minimalCompletionStage();
    }

    private synchronized void send(String text) {
        sends = sends.thenCompose(ignored -> {
            synchronized (this) {
                if (ended) return CompletableFuture.failedFuture(new Failure("Connection closed"));
                return socket.sendText(text, true);
            }
        });
        sends.whenComplete((ignored, error) -> { if (error != null) fail("Send failed"); });
    }

    private void arm(String message) {
        if (deadline != null) deadline.cancel(false);
        deadline = timer.schedule(() -> fail(message), timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    private synchronized void receive(String text) {
        if (ended || closing) return;
        try {
            JsonNode message = mapper.readTree(text);
            if (message == null || !message.isObject()) { fail("Invalid response"); return; }
            String reply = protocol.heartbeatReply(mapper, message);
            if (reply != null) { send(reply); return; }
            if (protocol.isLogin(message) && !ready) {
                if (!success(message)) { fail("Authentication rejected"); return; }
                ready = true;
                deadline.cancel(false);
                authenticated.complete(null);
                events.authenticated();
            } else if ("REAL".equals(message.path("trnm").asText())) {
                events.real(message);
            } else if (pending != null && operation.equals(message.path("trnm").asText())) {
                deadline.cancel(false);
                var result = pending;
                pending = null;
                operation = null;
                if (success(message)) result.complete(null);
                else {
                    var failure = new Failure("Subscription rejected");
                    result.completeExceptionally(failure);
                    events.failed(failure);
                }
            }
        } catch (Exception ignored) { fail("Message processing failed"); }
    }

    private boolean success(JsonNode message) {
        return "0".equals(message.path("return_code").asText());
    }

    private synchronized void fail(String message) {
        if (ended) return;
        Failure failure = new Failure(message);
        finish(failure);
        try { events.failed(failure); } catch (Exception ignored) { }
    }

    private void finish(Failure failure) {
        ended = true;
        ready = false;
        if (deadline != null) deadline.cancel(false);
        timer.shutdownNow();
        if (socket != null) socket.abort();
        if (handshake != null && !handshake.isDone()) handshake.cancel(true);
        connected.completeExceptionally(failure);
        authenticated.completeExceptionally(failure);
        if (pending != null) pending.completeExceptionally(failure);
        pending = null;
        operation = null;
    }

    @Override public synchronized void close() {
        if (ended || closing) return;
        closing = true;
        if (socket == null) { finish(new Failure("Connection closed")); return; }
        ready = false;
        var failure = new Failure("Connection closed");
        authenticated.completeExceptionally(failure);
        if (pending != null) pending.completeExceptionally(failure);
        pending = null;
        operation = null;
        socket.sendClose(WebSocket.NORMAL_CLOSURE, "").whenComplete((ws, error) -> {
            if (error != null) fail("Close failed");
        });
        arm("Close timed out");
    }

    private final class Receiver implements WebSocket.Listener {
        private final StringBuilder fragments = new StringBuilder();
        public void onOpen(WebSocket ws) {
            synchronized (KiwoomWebSocketClient.this) {
                if (ended) { ws.abort(); return; }
                socket = ws;
                connected.complete(null);
                try {
                    events.connected();
                    arm("Authentication timed out");
                    send(protocol.login(mapper, token.get()));
                } catch (Exception ignored) { fail("Authentication initialization failed"); }
            }
            ws.request(1);
        }
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            if (fragments.length() + data.length() > 1_048_576) {
                fail("Message too large");
                return null;
            }
            fragments.append(data);
            if (last) {
                String text = fragments.toString();
                fragments.setLength(0);
                receive(text);
            }
            ws.request(1);
            return null;
        }
        public CompletionStage<?> onClose(WebSocket ws, int status, String reason) {
            synchronized (KiwoomWebSocketClient.this) {
                if (!ended) {
                    finish(new Failure("Remote connection closed"));
                    try { events.closed(status); } catch (Exception ignored) { }
                }
            }
            return CompletableFuture.completedFuture(null);
        }
        public void onError(WebSocket ws, Throwable error) { fail("Transport failed"); }
    }
}
