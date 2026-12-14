package com.trade101.global.sse;

import com.trade101.domain.stock.gateway.LatestQuoteGateway;
import com.trade101.domain.stock.gateway.StockTradeReceived;
import com.trade101.global.event.EventAudience;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import com.trade101.infra.kiwoom.support.KiwoomFakeRealtimeServer;
import com.trade101.infra.kiwoom.support.ManualScheduler;
import com.trade101.infra.kiwoom.websocket.KiwoomRealtimeClientFactory;
import com.trade101.infra.kiwoom.websocket.KiwoomRealtimeTestClient;
import com.trade101.infra.kiwoom.websocket.KiwoomWebSocketClient;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.MockWebServer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

@TestPropertySource(properties = {
        "trade101.kiwoom.app-key=service",
        "trade101.kiwoom.secret-key=service-test",
        "trade101.kiwoom.realtime-public-symbols=005930"
})
abstract class RealtimeSseTestSupport extends SseHttpTestSupport {
    private static final JsonMapper JSON = new JsonMapper();
    static final String SYMBOL = "005930";

    @Autowired LatestQuoteGateway quotes;

    void assertStored(EventAudience audience, Event event) {
        var data = event.data();
        var stored = quotes.find(audience, data.path("stockCode").asText()).orElseThrow();
        assertEquals(Instant.parse(data.path("observedAt").asText()), stored.receivedAt());
        assertEquals(data.path("currentPrice").asInt(), ((StockTradeReceived) stored.data()).currentPrice().intValueExact());
    }

    @Autowired Brokers brokers;
    @Autowired TestControls controls;
    @Autowired SseConnectionRegistry registry;

    Stream member(String login) throws Exception {
        return connect(request("/api/sse/member").header("X-Test-Login", login));
    }

    java.net.http.HttpResponse<String> change(String login, String code, boolean subscribe) throws Exception {
        return rejected(request("/api/stocks/" + code + "/subscription")
                .setHeader("Accept", "application/json")
                .header("X-Test-Login", login)
                .method(subscribe ? "PUT" : "DELETE", HttpRequest.BodyPublishers.noBody()));
    }

    void firstSubscription(String login, String code) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(4).toNanos();
        while (System.nanoTime() - deadline < 0) {
            var response = change(login, code, true);
            if (response.statusCode() == 200) {
                return;
            }
            assertEquals(409, response.statusCode(), response.body());
            Thread.sleep(10);
        }
        fail("키움 계좌 등록이 완료되지 않았습니다.");
    }

    static String fixture(String type) throws Exception {
        try (var stream = RealtimeSseTestSupport.class.getResourceAsStream("/kiwoom/realtime/" + type + ".json")) {
            return new String(java.util.Objects.requireNonNull(stream).readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    @ComponentScan(basePackages = "com.trade101", useDefaultFilters = false, includeFilters = @ComponentScan.Filter(
            type = FilterType.REGEX,
            pattern = "com\\.trade101\\..*\\.(KiwoomLatestQuoteGateway|MemberRealtimeConnections|PublicRealtimeConnection|RealtimeSubscriptionController|RealtimeCommandPacer)"))
    static class RealtimeApp {
        @Bean
        Brokers brokers() throws Exception {
            return new Brokers();
        }

        @Bean
        KiwoomProperties kiwoomProperties() {
            var properties = new KiwoomProperties();
            properties.setAppKey("service");
            properties.setSecretKey("service-test");
            properties.setRealtimePublicSymbols(List.of(SYMBOL));
            return properties;
        }

        @Bean
        TestControls controls() {
            return new TestControls();
        }

        @Bean
        KiwoomCredentialProvider credentials(TestControls controls) {
            return new KiwoomCredentialProvider() {
                @Override
                public KiwoomCredential getServiceCredential() {
                    return new KiwoomCredential("service", "service-test");
                }

                @Override
                public KiwoomCredential getMemberCredential(Long memberId) {
                    controls.credentialGate.pause(memberId.toString());
                    if (memberId == 4) {
                        throw new com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException();
                    }
                    return new KiwoomCredential(memberId == 3 ? "service" : "member-" + memberId, "member-test");
                }
            };
        }

        @Bean
        KiwoomRealtimeClientFactory factory(Brokers brokers, KiwoomProperties properties, TestControls controls) {
            return new KiwoomRealtimeClientFactory(null, properties) {
                @Override
                public KiwoomWebSocketClient create(KiwoomCredential credential, KiwoomWebSocketClient.Events events) {
                    var fake = controls.fakeServer.get();
                    if (fake != null) {
                        var token = new AccessToken(KiwoomFakeRealtimeServer.token(credential.appKey()),
                                Instant.now().plusSeconds(600));
                        return KiwoomRealtimeTestClient.create(fake.uri(), () -> token, events);
                    }
                    Peer peer = switch (credential.appKey()) {
                        case "service" -> brokers.service;
                        case "member-1" -> brokers.alice;
                        case "member-2" -> brokers.bob;
                        default -> throw new AssertionError("Unexpected account");
                    };
                    var token = new AccessToken(credential.appKey() + "-test-token", Instant.now().plusSeconds(600));
                    HttpClient supplied = "member-1".equals(credential.appKey())
                            ? controls.nextAliceTransport.getAndSet(null) : null;
                    HttpClient transport = supplied == null ? HttpClient.newHttpClient() : supplied;
                    Duration timeout = supplied == null ? Duration.ofSeconds(2) : Duration.ofSeconds(8);
                    return new KiwoomWebSocketClient(transport, peer.uri(), () -> token, timeout, events);
                }

                @Override
                public void invalidate(KiwoomCredential credential, AccessToken rejected) {
                }
            };
        }

        @Bean
        SseMemberIdentity identity(TestControls controls) {
            return new SseMemberIdentity() {
                @Override
                public OptionalLong authenticatedMember(jakarta.servlet.http.HttpServletRequest request) {
                    return authenticatedOwner(request).map(owner -> OptionalLong.of(owner.memberId()))
                            .orElseGet(OptionalLong::empty);
                }

                @Override
                public Optional<Owner> authenticatedOwner(jakarta.servlet.http.HttpServletRequest request) {
                    String login = request.getHeader("X-Test-Login");
                    controls.identityGate.pause(login);
                    if ("alice".equals(login) || "alice-second".equals(login) || "alice-delayed".equals(login)) {
                        return Optional.of(new Owner(1, login));
                    }
                    if ("bob".equals(login) || "bob-second".equals(login)) {
                        return Optional.of(new Owner(2, login));
                    }
                    if ("collision".equals(login)) {
                        return Optional.of(new Owner(3, login));
                    }
                    if ("missing".equals(login)) {
                        return Optional.of(new Owner(4, login));
                    }
                    return Optional.empty();
                }
            };
        }
    }

    static final class TestControls {
        final Gate identityGate = new Gate();
        final Gate credentialGate = new Gate();
        final AtomicReference<HttpClient> nextAliceTransport = new AtomicReference<>();
        // #47 테스트는 관찰대로 동작하는 가짜 서버를 고른다. 비어 있으면 기존 Peer로 연결한다.
        final AtomicReference<KiwoomFakeRealtimeServer> fakeServer = new AtomicReference<>();
        final ManualScheduler scheduler = new ManualScheduler();

        void useFakeServer(KiwoomFakeRealtimeServer server) {
            fakeServer.set(server);
        }

        void usePeers() {
            fakeServer.set(null);
        }
    }

    static final class Gate implements AutoCloseable {
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private volatile String target;

        Gate hold(String target) {
            this.target = target;
            return this;
        }

        void pause(String candidate) {
            if (target != null && target.equals(candidate)) {
                entered.countDown();
                try {
                    assertTrue(release.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
            }
        }

        void awaitEntered() throws InterruptedException {
            assertTrue(entered.await(4, TimeUnit.SECONDS));
        }

        @Override
        public void close() {
            release.countDown();
        }
    }

    static final class Brokers implements AutoCloseable {
        final Peer service = new Peer();
        final Peer alice = new Peer();
        final Peer bob = new Peer();

        Brokers() throws Exception {}

        @Override
        public void close() throws Exception {
            service.close();
            alice.close();
            bob.close();
        }
    }

    static final class Peer implements AutoCloseable {
        final MockWebServer server = new MockWebServer();
        final AtomicInteger opened = new AtomicInteger();
        final AtomicInteger active = new AtomicInteger();
        final AtomicInteger peakActive = new AtomicInteger();
        private final AtomicReference<CountDownLatch> nextLogin = new AtomicReference<>();
        final LinkedBlockingQueue<JsonNode> commands = new LinkedBlockingQueue<>();
        private volatile WebSocket socket;
        private final AtomicBoolean reject = new AtomicBoolean();
        private final AtomicBoolean rejectLogin = new AtomicBoolean();
        private final AtomicBoolean ignoreResponse = new AtomicBoolean();
        final Gate commandGate = new Gate();

        Peer() throws Exception {
            server.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    return new MockResponse().withWebSocketUpgrade(listener());
                }
            });
            server.start();
        }

        private WebSocketListener listener() {
            return new WebSocketListener() {
                private boolean counted;

                @Override
                public void onOpen(WebSocket webSocket, okhttp3.Response response) {
                    socket = webSocket;
                    opened.incrementAndGet();
                    peakActive.accumulateAndGet(active.incrementAndGet(), Math::max);
                    counted = true;
                }

                @Override
                public void onMessage(WebSocket webSocket, String text) {
                    var message = JSON.readTree(text);
                    String operation = message.path("trnm").asText();
                    boolean loginCommand = "LOGIN".equals(operation);
                    int code = (loginCommand ? rejectLogin.getAndSet(false) : reject.getAndSet(false)) ? 1 : 0;
                    commands.add(message);
                    CountDownLatch login = loginCommand ? nextLogin.getAndSet(null) : null;
                    if (login != null) {
                        try {
                            if (!login.await(4, TimeUnit.SECONDS)) {
                                webSocket.cancel();
                                return;
                            }
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                    commandGate.pause(operation);
                    commandGate.pause(message.at("/data/0/type/0").asText());
                    if (loginCommand || !ignoreResponse.getAndSet(false)) {
                        webSocket.send("{\"trnm\":\"" + operation + "\",\"return_code\":" + code + "}");
                    }
                }

                @Override
                public void onClosing(WebSocket webSocket, int code, String reason) {
                    markClosed();
                    webSocket.close(code, "");
                }

                @Override
                public void onFailure(WebSocket webSocket, Throwable failure, okhttp3.Response response) {
                    markClosed();
                }

                private void markClosed() {
                    if (counted) {
                        active.decrementAndGet();
                        counted = false;
                    }
                }
            };
        }

        CountDownLatch holdNextLogin() {
            var latch = new CountDownLatch(1);
            nextLogin.set(latch);
            return latch;
        }

        URI uri() {
            return URI.create(server.url("/api/websocket").toString().replace("http:", "ws:"));
        }

        JsonNode next() throws Exception {
            var command = commands.poll(4, TimeUnit.SECONDS);
            assertNotNull(command);
            return command;
        }

        void send(String message) {
            assertTrue(socket.send(message));
        }

        void disconnect() {
            assertTrue(socket.close(1000, ""));
        }

        void rejectNextRequest() {
            reject.set(true);
        }

        void rejectNextLogin() {
            rejectLogin.set(true);
        }

        void ignoreNextResponse() {
            ignoreResponse.set(true);
        }

        @Override
        public void close() throws Exception {
            if (socket != null) {
                socket.close(1000, "");
            }
            server.close();
        }
    }
}
