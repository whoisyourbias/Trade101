package com.trade101.infra.kiwoom.websocket;

import static com.trade101.infra.kiwoom.websocket.KiwoomMockWebSocketReport.Status.*;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomTokenProvider;
import com.trade101.infra.kiwoom.client.KiwoomRateLimiter;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class KiwoomMockWebSocketSession implements AutoCloseable {
    static final Duration STEP = Duration.ofSeconds(10);
    static final URI REST = URI.create("https://mockapi.kiwoom.com");
    static final URI SOCKET = URI.create("wss://mockapi.kiwoom.com:10000/api/websocket");

    private final KiwoomMockWebSocketReport report;
    private final String label;
    private final KiwoomWebSocketClient client;
    private final Duration timeout;
    private final CountDownLatch terminal = new CountDownLatch(1);
    private volatile boolean closing;
    private volatile boolean handshakeRejected;
    private volatile Long openedAt;
    private volatile Long endedAt;
    private volatile KiwoomMockWebSocketReport.Status terminalStatus;

    KiwoomMockWebSocketSession(HttpClient http, URI endpoint, AccessToken token, Duration timeout,
            KiwoomMockWebSocketReport report, String label, Consumer<JsonNode> real,
            Consumer<KiwoomWebSocketClient.Observation> observer) {
        this(http, endpoint, () -> token, timeout, report, label, real, observer);
    }

    KiwoomMockWebSocketSession(HttpClient http, URI endpoint, Supplier<AccessToken> token, Duration timeout,
            KiwoomMockWebSocketReport report, String label, Consumer<JsonNode> real,
            Consumer<KiwoomWebSocketClient.Observation> observer) {
        this.report = report;
        this.label = label;
        this.timeout = timeout;
        client = new KiwoomWebSocketClient(http, endpoint, token, timeout,
                new KiwoomWebSocketClient.Events() {
                    @Override
                    public void connected() {
                        openedAt = System.nanoTime();
                        report.stage(label, "OPENED", OK, "");
                    }

                    @Override
                    public void authenticated() {
                        report.stage(label, "AUTHENTICATED", OK, "");
                    }

                    @Override
                    public void real(JsonNode message) {
                        real.accept(message);
                    }

                    @Override
                    public void closed(int code) {
                        terminate("CLOSE", closing ? LOCAL_CLOSED : REMOTE_CLOSED, "code=" + code);
                    }

                    @Override
                    public void failed(KiwoomWebSocketClient.Failure failure) {
                        if (!"Subscription rejected".equals(failure.getMessage())) {
                            var status = handshakeRejected ? REJECTED : failureStatus(failure);
                            boolean localClose = "Close timed out".equals(failure.getMessage())
                                    || "Close failed".equals(failure.getMessage());
                            terminate("TERMINAL", status, "localCloseFailure=" + localClose);
                        }
                    }
                }, observation -> {
                    if (observation == KiwoomWebSocketClient.Observation.HANDSHAKE_REJECTED) {
                        handshakeRejected = true;
                    }
                    observer.accept(observation);
                });
    }

    static HttpClient http() {
        return HttpClient.newBuilder().connectTimeout(STEP).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    static final class Tokens {
        private final KiwoomAuthApi auth;
        private final KiwoomTokenProvider provider;
        private final AtomicInteger status = new AtomicInteger();

        private static final class Live {
            private static final Tokens INSTANCE = new Tokens(http(), REST);
        }

        static Tokens live() {
            return Live.INSTANCE;
        }

        Tokens(HttpClient http, URI endpoint) {
            var factory = new JdkClientHttpRequestFactory(http);
            factory.setReadTimeout(STEP);
            var rest = RestClient.builder().baseUrl(endpoint.toString()).requestFactory(factory)
                    .requestInterceptor((request, body, execution) -> {
                        var response = execution.execute(request, body);
                        try {
                            status.set(response.getStatusCode().value());
                            return response;
                        } catch (java.io.IOException | RuntimeException error) {
                            response.close();
                            throw error;
                        }
                    }).build();
            auth = new KiwoomAuthApi(rest, new KiwoomRateLimiter(), new JsonMapper());
            provider = new KiwoomTokenProvider(auth);
        }

        AccessToken primary(KiwoomMockWebSocketEnvironment environment, KiwoomMockWebSocketReport report,
                String label) {
            AccessToken supplied = environment.suppliedPrimaryToken();
            if (supplied != null) {
                report.stage(label, "TOKEN", OK, "source=SUPPLIED");
                return supplied;
            }
            return obtain(() -> provider.get(environment.primary()), report, label);
        }

        AccessToken issue(KiwoomCredential credential, KiwoomMockWebSocketReport report, String label) {
            return obtain(() -> auth.issue(credential), report, label);
        }

        private AccessToken obtain(Supplier<AccessToken> request,
                KiwoomMockWebSocketReport report, String label) {
            status.set(0);
            long started = System.nanoTime();
            try {
                AccessToken token = request.get();
                report.stage(label, "TOKEN", OK, (status.get() == 0 ? "source=CACHE " : "source=ISSUE ")
                        + tokenDetails(started));
                return token;
            } catch (RuntimeException error) {
                report.stage(label, "TOKEN", FAILED, tokenDetails(started));
                return null;
            }
        }

        private String tokenDetails(long started) {
            int code = status.get();
            String http = code == 0 ? "UNOBSERVED" : String.valueOf(code);
            return "http=" + http + " elapsedMs=" + elapsed(started) + " limitMs=" + STEP.toMillis();
        }
    }

    KiwoomMockWebSocketReport.Status connect() throws InterruptedException {
        return observe("CONNECT", client.connect());
    }

    KiwoomMockWebSocketReport.Status login() throws InterruptedException {
        return observe("LOGIN", client.authentication());
    }

    boolean loginFrameSent() {
        return client.loginFrameSent();
    }

    KiwoomWebSocketClient client() {
        return client;
    }

    boolean open() {
        return client.isAuthenticated();
    }

    Long openedAt() {
        return openedAt;
    }

    Long endedAt() {
        return endedAt;
    }

    KiwoomMockWebSocketReport.Status terminalStatus() {
        var status = terminalStatus;
        return status == null ? NOT_OBSERVED : status;
    }

    private void terminate(String stage, KiwoomMockWebSocketReport.Status status, String detail) {
        endedAt = System.nanoTime();
        terminalStatus = status;
        report.stage(label, stage, status, detail);
        terminal.countDown();
    }

    boolean awaitTermination(Duration duration) throws InterruptedException {
        return terminal.await(duration.toMillis(), TimeUnit.MILLISECONDS);
    }

    KiwoomMockWebSocketReport.Status observe(String stage, CompletionStage<Void> future) throws InterruptedException {
        long started = System.nanoTime();
        var result = OK;
        try {
            future.toCompletableFuture().get(timeout.toMillis() + 100, TimeUnit.MILLISECONDS);
        } catch (TimeoutException error) {
            result = TIMEOUT;
        } catch (ExecutionException error) {
            result = failureStatus(error.getCause());
        }
        if ("CONNECT".equals(stage) && handshakeRejected) {
            result = REJECTED;
        }
        String details = "elapsedMs=" + elapsed(started) + " limitMs=" + timeout.toMillis();
        if ("LOGIN".equals(stage)) {
            details += " requestSent=" + loginFrameSent();
        }
        report.stage(label, stage, result, details);
        return result;
    }

    static long elapsed(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }

    private static KiwoomMockWebSocketReport.Status failureStatus(Throwable error) {
        if (!(error instanceof KiwoomWebSocketClient.Failure)) {
            return FAILED;
        }

        return switch (error.getMessage()) {
            case "Authentication rejected", "Subscription rejected" -> REJECTED;
            case "Connection timed out", "Authentication timed out", "Response timed out", "Close timed out" -> TIMEOUT;
            case "Remote connection closed" -> REMOTE_CLOSED;
            case "Connection closed" -> LOCAL_CLOSED;
            case "Transport failed", "Send failed", "Close failed" -> TRANSPORT_FAILED;
            default -> FAILED;
        };
    }

    @Override
    public void close() throws InterruptedException {
        if (terminal.getCount() != 0) {
            closing = true;
            client.close();
            if (!awaitTermination(timeout.plusMillis(100))) {
                report.stage(label, "CLOSE", NOT_OBSERVED, "limitMs=" + timeout.toMillis());
            }
        }
    }
}
