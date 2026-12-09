package com.trade101.infra.kiwoom.websocket;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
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

    @FunctionalInterface
    public interface FrameDispatch {
        CompletableFuture<?> send(Supplier<CompletableFuture<?>> transmission);
    }

    public enum LoginRejection {
        NONE, TOKEN_INVALID, UNKNOWN
    }

    /** 키움 REG·REMOVE 거절 분류. 원문 코드와 메시지는 상위 계층에 넘기지 않는다. */
    public enum SubscriptionRejection {
        NONE, RATE_LIMITED, LIMIT_EXCEEDED, OTHER
    }

    /** 토큰 발급 실패 원인. 키 오류·IP 미등록은 사람이 고쳐야 하므로 재시도하지 않는다. */
    public enum TokenFailure {
        NONE, CREDENTIAL_REJECTED, TRANSIENT
    }

    public static final class Failure extends RuntimeException {
        private final LoginRejection rejection;
        private final SubscriptionRejection subscriptionRejection;
        private final TokenFailure tokenFailure;
        private final transient AccessToken rejectedToken;

        private Failure(String message) {
            this(message, LoginRejection.NONE, SubscriptionRejection.NONE, TokenFailure.NONE, null);
        }

        private Failure(String message, LoginRejection rejection, SubscriptionRejection subscriptionRejection,
                TokenFailure tokenFailure, AccessToken rejectedToken) {
            super(message);
            this.rejection = rejection;
            this.subscriptionRejection = subscriptionRejection;
            this.tokenFailure = tokenFailure;
            this.rejectedToken = rejectedToken;
        }

        private static Failure loginRejected(LoginRejection rejection, AccessToken token) {
            return new Failure("Authentication rejected", rejection, SubscriptionRejection.NONE,
                    TokenFailure.NONE, token);
        }

        private static Failure subscriptionRejected(SubscriptionRejection rejection) {
            return new Failure("Subscription rejected", LoginRejection.NONE, rejection, TokenFailure.NONE, null);
        }

        private static Failure tokenUnavailable(TokenFailure cause) {
            return new Failure("Token acquisition failed", LoginRejection.NONE, SubscriptionRejection.NONE,
                    cause, null);
        }

        public LoginRejection loginRejection() {
            return rejection;
        }

        public SubscriptionRejection subscriptionRejection() {
            return subscriptionRejection;
        }

        public TokenFailure tokenFailure() {
            return tokenFailure;
        }

        /** LOGIN이 거절됐을 때 그 LOGIN에 쓴 토큰. 토큰 캐시에서 이 토큰만 버리는 데 쓴다. */
        public AccessToken rejectedToken() {
            return rejectedToken;
        }
    }

    enum Observation {
        HANDSHAKE_REJECTED, PING_RECEIVED, PING_SENT, PING_SEND_FAILED, SERVER_MESSAGE, REGISTERED, REMOVED
    }

    private final Consumer<Observation> observer;
    private final HttpClient http;
    private final URI endpoint;
    private final Duration timeout;
    private final Supplier<AccessToken> tokens;
    private final KiwoomWebSocketProtocol protocol = new KiwoomWebSocketProtocol();
    private final Events events;
    private final ScheduledExecutorService timer;
    private final FrameDispatch frameDispatch;
    private final CompletableFuture<Void> connected = new CompletableFuture<>();
    private final CompletableFuture<Void> authenticated = new CompletableFuture<>();
    private final CompletableFuture<Void> terminated = new CompletableFuture<>();
    private CompletableFuture<AccessToken> tokenTask;
    private AccessToken loginToken;
    private boolean loginQueued;
    private CompletableFuture<?> loginTransmission;
    private boolean loginFrameSentAtEnd;

    private WebSocket socket;
    private CompletableFuture<WebSocket> handshake;
    private boolean handshakeResolved;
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

    public KiwoomWebSocketClient(HttpClient http, URI endpoint, Supplier<AccessToken> tokens,
            Duration timeout, Events events, FrameDispatch frameDispatch) {
        this(http, endpoint, tokens, timeout, events, createTimer(), null, frameDispatch);
    }

    KiwoomWebSocketClient(HttpClient http, URI endpoint, Supplier<AccessToken> tokens,
            Duration timeout, Events events, ScheduledExecutorService timer) {
        this(http, endpoint, tokens, timeout, events, timer, null, Supplier::get);
    }

    KiwoomWebSocketClient(HttpClient http, URI endpoint, Supplier<AccessToken> tokens,
            Duration timeout, Events events, Consumer<Observation> observer) {
        this(http, endpoint, tokens, timeout, events, createTimer(), observer, Supplier::get);
    }

    private KiwoomWebSocketClient(HttpClient http, URI endpoint, Supplier<AccessToken> tokens,
            Duration timeout, Events events, ScheduledExecutorService timer, Consumer<Observation> observer,
            FrameDispatch frameDispatch) {
        this.observer = observer;
        this.http = Objects.requireNonNull(http);
        this.endpoint = Objects.requireNonNull(endpoint);
        this.tokens = Objects.requireNonNull(tokens);
        this.timeout = Objects.requireNonNull(timeout);
        this.events = Objects.requireNonNull(events);
        this.timer = Objects.requireNonNull(timer);
        this.frameDispatch = Objects.requireNonNull(frameDispatch);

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
        handshakeResolved = true;
        if (ended) {
            if (webSocket != null) {
                webSocket.abort();
            }
            terminated.complete(null);
            return;
        }
        if (error != null) {
            Throwable cause = error instanceof CompletionException ? error.getCause() : error;
            if (!ended && cause instanceof WebSocketHandshakeException) {
                observe(Observation.HANDSHAKE_REJECTED);
            }
            fail("Connection failed");
        }
    }

    public CompletionStage<Void> termination() {
        return terminated.minimalCompletionStage();
    }

    /** 인증 대기 중인 연결은 재사용할 수 있지만 종료가 시작된 연결은 전송 종료까지 대기한다. */
    synchronized boolean canReuse() {
        return started && !closing && !ended;
    }

    public CompletionStage<Void> authentication() {
        return authenticated.minimalCompletionStage();
    }

    public synchronized boolean isAuthenticated() {
        return ready && !closing && !ended;
    }

    synchronized boolean loginFrameSent() {
        if (ended) {
            return loginFrameSentAtEnd;
        }

        return loginTransmission != null && loginTransmission.isDone()
                && !loginTransmission.isCompletedExceptionally();
    }

    private synchronized void handleToken(AccessToken token, Throwable error) {
        tokenTask = null;

        if (ended || closing) {
            return;
        }
        if (error != null) {
            fail(Failure.tokenUnavailable(tokenFailure(error)));
            return;
        }

        try {
            String login = protocol.login(token);
            loginToken = token;
            loginQueued = true;
            send(login, true);
            loginTransmission = sends;
        } catch (Exception ignored) {
            fail("Login initialization failed");
        }
    }

    private static TokenFailure tokenFailure(Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        if (cause instanceof KiwoomException exception) {
            var code = exception.getErrorCode();
            if (code == ErrorCode.KIWOOM_CREDENTIAL_INVALID || code == ErrorCode.KIWOOM_IP_UNREGISTERED) {
                return TokenFailure.CREDENTIAL_REJECTED;
            }
        }
        return TokenFailure.TRANSIENT;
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
        send(body, "REG".equals(requestedOperation));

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

    private synchronized CompletableFuture<?> send(String text, boolean guarded) {
        sends = sends.thenCompose(ignored -> {
            synchronized (this) {
                if (ended || guarded && closing) {
                    return CompletableFuture.<Void>failedFuture(new Failure("Connection closed"));
                }

                var sent = guarded ? frameDispatch.send(() -> socket.sendText(text, true))
                        : socket.sendText(text, true);
                return sent.thenApply(ignoredResult -> (Void) null);
            }
        });
        return sends.whenComplete((ignored, error) -> {
            if (error != null) {
                fail("Send failed");
            }
        });
    }

    private void observe(Observation observation) {
        if (observer != null) {
            try {
                observer.accept(observation);
            } catch (RuntimeException ignored) {
                // 검증 결과 수집 실패가 연결 동작에 영향을 주지 않게 한다.
            }
        }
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
            if (message.type() == KiwoomWebSocketProtocol.MessageType.MALFORMED_JSON) {
                if (!ready) {
                    fail("Message processing failed");
                }
                return null;
            }
            if (message.type() == KiwoomWebSocketProtocol.MessageType.PING) {
                observe(Observation.PING_RECEIVED);
                send(text, false).whenComplete((ignored, error) ->
                        observe(error == null ? Observation.PING_SENT : Observation.PING_SEND_FAILED));
                return null;
            }

            if (message.type() == KiwoomWebSocketProtocol.MessageType.LOGIN) {
                handleLogin(message.body());
                return null;
            }
            if (!ready) {
                fail("Message received before authentication");
                return null;
            }

            switch (message.type()) {
                case REAL -> {
                    observe(Observation.SERVER_MESSAGE);
                    return message.body();
                }
                case REG, REMOVE -> {
                    if (isPendingResponse(message.body())) {
                        observe(Observation.SERVER_MESSAGE);
                        handleSubscriptionResponse(message.body());
                    }
                }
                default -> { }
            }
        } catch (Exception ignored) {
            fail("Message processing failed");
        }
        return null;
    }

    private void handleLogin(JsonNode message) {
        if (!loginQueued || ready) {
            fail("Unexpected login response");
            return;
        }
        if (!protocol.successful(message)) {
            fail(Failure.loginRejected(protocol.loginRejection(message), loginToken));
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
        String completedOperation = operation;
        operation = null;

        if (protocol.successful(message)) {
            observe("REG".equals(completedOperation) ? Observation.REGISTERED : Observation.REMOVED);
            result.complete(null);
        } else {
            var failure = Failure.subscriptionRejected(protocol.subscriptionRejection(message));
            result.completeExceptionally(failure);
            events.failed(failure);
        }
    }

    private void fail(String message) {
        fail(new Failure(message));
    }

    private synchronized void fail(Failure failure) {
        if (ended) {
            return;
        }

        finish(failure);
        if (socket != null) {
            socket.abort();
        }
        confirmTermination();

        try {
            events.failed(failure);
        } catch (Exception ignored) {
        }
    }

    private void finish(Failure failure) {
        loginFrameSentAtEnd = loginFrameSent();
        loginTransmission = null;
        ended = true;
        ready = false;
        loginQueued = false;

        cancelDeadline();
        timer.shutdownNow();

        if (tokenTask != null) {
            tokenTask.cancel(true);
        }

        connected.completeExceptionally(failure);
        authenticated.completeExceptionally(failure);
        failPendingRequest(failure);
    }

    private void confirmTermination() {
        // 취소된 Future만으로는 늦게 생성될 소켓이 닫혔는지 알 수 없다.
        if (socket != null || handshake == null || handshakeResolved) {
            terminated.complete(null);
        }
    }

    private CompletionStage<Void> finishCloseOutput(WebSocket webSocket) {
        if (webSocket.isOutputClosed()) {
            abortClosedTransport(webSocket);
            return CompletableFuture.completedFuture(null);
        }

        // 원격 Close는 입력만 닫는다. 응답 전송 또는 타임아웃 뒤 전송 종료를 알린다.
        return webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "")
                .orTimeout(timeout.toNanos(), TimeUnit.NANOSECONDS)
                .handle((ignored, error) -> {
                    abortClosedTransport(webSocket);
                    return null;
                });
    }

    private void abortClosedTransport(WebSocket webSocket) {
        webSocket.abort();
        terminated.complete(null);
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
            confirmTermination();
            return;
        }

        ready = false;
        loginQueued = false;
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
                    return finishCloseOutput(webSocket);
                }
                return CompletableFuture.completedFuture(null);
            }
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            fail("Transport failed");
        }
    }
}
