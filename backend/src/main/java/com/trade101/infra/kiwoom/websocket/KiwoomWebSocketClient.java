package com.trade101.infra.kiwoom.websocket;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;

/**
 * HttpClient의 수명은 호출자가 관리한다.
 * 콜백에서 이 클라이언트의 완료 결과를 동기 대기하면 수신 처리가 멈출 수 있다.
 */
public final class KiwoomWebSocketClient implements AutoCloseable {
    private static final int ABNORMAL_CLOSURE = 1006;
    private static final int MAX_TEXT_MESSAGE_LENGTH = 1_048_576;

    public interface Events {
        default void connected() {}

        default void authenticated() {}

        default void real(JsonNode message) {}

        default void closed(int status) {}

        default void failed(Failure failure) {}
    }

    public static final class Failure extends RuntimeException {
        private Failure(String message) {
            super(message);
        }
    }

    private final HttpClient http;
    private final URI endpoint;
    private final Duration timeout;
    private final Supplier<AccessToken> tokens;
    private final KiwoomWebSocketProtocol protocol = new KiwoomWebSocketProtocol();
    private final Events events;
    private final ScheduledExecutorService timer;
    private final CompletableFuture<Void> connected = new CompletableFuture<>();
    private final CompletableFuture<Void> authenticated = new CompletableFuture<>();
    private CompletableFuture<AccessToken> tokenTask;
    private boolean loginSent;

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
    private long timeoutGeneration;

    public KiwoomWebSocketClient(HttpClient http, URI endpoint, KiwoomAuthApi auth,
            KiwoomCredential credential, Duration timeout, Events events) {
        this(http, endpoint, () -> auth.issue(credential), timeout, events);
        Objects.requireNonNull(auth);
        Objects.requireNonNull(credential);
    }

    public KiwoomWebSocketClient(HttpClient http, URI endpoint, Supplier<AccessToken> tokens,
            Duration timeout, Events events) {
        this(http, endpoint, tokens, timeout, events, createTimer());
    }

    KiwoomWebSocketClient(HttpClient http, URI endpoint, Supplier<AccessToken> tokens,
            Duration timeout, Events events, ScheduledExecutorService timer) {
        this.http = Objects.requireNonNull(http);
        this.endpoint = Objects.requireNonNull(endpoint);
        this.tokens = Objects.requireNonNull(tokens);
        this.timeout = Objects.requireNonNull(timeout);
        this.events = Objects.requireNonNull(events);
        this.timer = Objects.requireNonNull(timer);

        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("Positive timeout required");
        }
    }

    private static ScheduledExecutorService createTimer() {
        return Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "kiwoom-websocket-timeout");
            thread.setDaemon(true);
            return thread;
        });
    }

    public synchronized CompletionStage<Void> connect() {
        if (started || ended) {
            return CompletableFuture.failedFuture(new Failure("Connection unavailable"));
        }

        started = true;
        arm("Connection timed out");

        try {
            handshake = http.newWebSocketBuilder()
                    .connectTimeout(timeout)
                    .buildAsync(endpoint, new Receiver());
            handshake.whenComplete(this::handleHandshake);
        } catch (Exception ignored) {
            fail("Connection failed");
        }

        return connected.minimalCompletionStage();
    }

    private synchronized void handleHandshake(WebSocket webSocket, Throwable error) {
        if (error != null) {
            fail("Connection failed");
        } else if (ended) {
            webSocket.abort();
        }
    }

    public CompletionStage<Void> authentication() {
        return authenticated.minimalCompletionStage();
    }

    public synchronized boolean isAuthenticated() {
        return ready && !closing && !ended;
    }

    private synchronized void handleToken(AccessToken token, Throwable error) {
        tokenTask = null;

        if (ended || closing) {
            return;
        }
        if (error != null) {
            fail("Token acquisition failed");
            return;
        }

        try {
            String login = protocol.login(token);
            loginSent = true;
            send(login);
        } catch (Exception ignored) {
            fail("Login initialization failed");
        }
    }

    public CompletionStage<Void> register(String group, String refresh, List<String> items, List<String> types) {
        return subscription("REG", group, refresh, items, types);
    }

    public CompletionStage<Void> remove(String group, List<String> items, List<String> types) {
        return subscription("REMOVE", group, "1", items, types);
    }

    private synchronized CompletionStage<Void> subscription(String requestedOperation, String group, String refresh,
            List<String> items, List<String> types) {
        if (isRequestUnavailable()) {
            return CompletableFuture.failedFuture(new Failure("Request unavailable"));
        }
        if (!isValidSubscription(group, refresh, items, types)) {
            return CompletableFuture.failedFuture(new Failure("Invalid subscription"));
        }

        String body = protocol.subscription(requestedOperation, group, refresh, items, types);
        operation = requestedOperation;
        pending = new CompletableFuture<>();
        var result = pending;

        arm("Response timed out");
        send(body);

        return result.minimalCompletionStage();
    }

    private boolean isRequestUnavailable() {
        return ended || closing || !ready || pending != null;
    }

    private boolean isValidSubscription(String group, String refresh, List<String> items, List<String> types) {
        return isValidGroup(group)
                && isValidRefresh(refresh)
                && isValidItems(items)
                && isValidTypes(types);
    }

    private boolean isValidGroup(String group) {
        return group != null && !group.isBlank() && group.length() <= 4;
    }

    private boolean isValidRefresh(String refresh) {
        return "0".equals(refresh) || "1".equals(refresh);
    }

    private boolean isValidItems(List<String> items) {
        return items != null && items.stream().noneMatch(Objects::isNull);
    }

    private boolean isValidTypes(List<String> types) {
        return types != null && !types.isEmpty() && types.stream().allMatch(this::isValidType);
    }

    private boolean isValidType(String type) {
        return type != null && type.length() == 2;
    }

    private synchronized void send(String text) {
        sends = sends.thenCompose(ignored -> {
            synchronized (this) {
                if (ended) {
                    return CompletableFuture.failedFuture(new Failure("Connection closed"));
                }

                return socket.sendText(text, true);
            }
        });
        sends.whenComplete((ignored, error) -> {
            if (error != null) {
                fail("Send failed");
            }
        });
    }

    private void arm(String message) {
        if (ended) {
            return;
        }

        cancelDeadline();
        long generation = timeoutGeneration;
        deadline = timer.schedule(() -> onTimeout(generation, message), timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    private synchronized void onTimeout(long generation, String message) {
        if (!ended && generation == timeoutGeneration) {
            fail(message);
        }
    }

    private void cancelDeadline() {
        timeoutGeneration++;
        if (deadline != null) {
            deadline.cancel(false);
            deadline = null;
        }
    }

    private void receive(String text) {
        JsonNode real = handleMessage(text);
        if (real == null) {
            return;
        }

        // 수신 순서를 유지하면서 REAL 콜백이 타임아웃과 close의 상태 락을 점유하지 않게 한다.
        try {
            events.real(real);
        } catch (Exception ignored) {
            synchronized (this) {
                if (!closing) {
                    fail("Message processing failed");
                }
            }
        }
    }

    private synchronized JsonNode handleMessage(String text) {
        if (ended || closing) {
            return null;
        }

        try {
            var message = protocol.parse(text);
            if (message.type() == KiwoomWebSocketProtocol.MessageType.PING) {
                send(text);
            } else if (message.type() == KiwoomWebSocketProtocol.MessageType.LOGIN) {
                handleLogin(message.body());
            } else if (!ready) {
                fail("Message received before authentication");
            } else if (message.type() == KiwoomWebSocketProtocol.MessageType.REAL) {
                return message.body();
            } else if (isPendingResponse(message.body())) {
                handleSubscriptionResponse(message.body());
            }
        } catch (Exception ignored) {
            fail("Message processing failed");
        }
        return null;
    }

    private void handleLogin(JsonNode message) {
        if (!loginSent || ready) {
            fail("Unexpected login response");
            return;
        }
        if (!protocol.successful(message)) {
            fail("Authentication rejected");
            return;
        }

        cancelDeadline();
        ready = true;
        events.authenticated();

        if (!ended && !closing) {
            authenticated.complete(null);
        }
    }

    private boolean isPendingResponse(JsonNode message) {
        return pending != null && operation.equals(message.path("trnm").asText());
    }

    private void handleSubscriptionResponse(JsonNode message) {
        cancelDeadline();
        var result = pending;
        pending = null;
        operation = null;

        if (protocol.successful(message)) {
            result.complete(null);
        } else {
            var failure = new Failure("Subscription rejected");
            result.completeExceptionally(failure);
            events.failed(failure);
        }
    }

    private synchronized void fail(String message) {
        if (ended) {
            return;
        }

        Failure failure = new Failure(message);
        finish(failure);
        if (socket != null) {
            socket.abort();
        }

        try {
            events.failed(failure);
        } catch (Exception ignored) {
        }
    }

    private void finish(Failure failure) {
        ended = true;
        ready = false;
        loginSent = false;

        cancelDeadline();
        timer.shutdownNow();

        if (handshake != null && !handshake.isDone()) {
            handshake.cancel(true);
        }

        if (tokenTask != null) {
            tokenTask.cancel(true);
        }

        connected.completeExceptionally(failure);
        authenticated.completeExceptionally(failure);
        failPendingRequest(failure);
    }

    private void failPendingRequest(Failure failure) {
        if (pending != null) {
            pending.completeExceptionally(failure);
        }

        pending = null;
        operation = null;
    }

    @Override
    public synchronized void close() {
        if (ended || closing) {
            return;
        }

        closing = true;
        if (socket == null) {
            finish(new Failure("Connection closed"));
            return;
        }

        ready = false;
        loginSent = false;
        var failure = new Failure("Connection closed");
        authenticated.completeExceptionally(failure);
        if (tokenTask != null) {
            tokenTask.cancel(true);
        }
        failPendingRequest(failure);

        socket.sendClose(WebSocket.NORMAL_CLOSURE, "").whenComplete((webSocket, error) -> {
            if (error != null) {
                fail("Close failed");
            }
        });
        arm("Close timed out");
    }

    private final class Receiver implements WebSocket.Listener {
        private final StringBuilder fragments = new StringBuilder();

        @Override
        public void onOpen(WebSocket webSocket) {
            synchronized (KiwoomWebSocketClient.this) {
                if (ended) {
                    webSocket.abort();
                    return;
                }

                socket = webSocket;
                cancelDeadline();
                arm("Authentication timed out");
                connected.complete(null);

                try {
                    events.connected();
                    if (!ended && !closing) {
                        // REST 토큰 조회가 수신 스레드를 막아 PING 처리를 지연하지 않도록 한다.
                        tokenTask = CompletableFuture.supplyAsync(tokens);
                        tokenTask.whenComplete(KiwoomWebSocketClient.this::handleToken);
                    }
                } catch (Exception ignored) {
                    fail("Authentication initialization failed");
                }
            }

            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            if (fragments.length() + data.length() > MAX_TEXT_MESSAGE_LENGTH) {
                fail("Message too large");
                return null;
            }

            fragments.append(data);
            if (last) {
                String text = fragments.toString();
                fragments.setLength(0);
                receive(text);
            }

            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int status, String reason) {
            synchronized (KiwoomWebSocketClient.this) {
                if (status == ABNORMAL_CLOSURE) {
                    fail("Transport failed");
                    return CompletableFuture.completedFuture(null);
                }

                if (!ended) {
                    finish(new Failure("Remote connection closed"));

                    try {
                        events.closed(status);
                    } catch (Exception ignored) {
                    }
                }
            }

            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            fail("Transport failed");
        }
    }
}
