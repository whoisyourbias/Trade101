package com.trade101.infra.kiwoom.websocket;

import com.trade101.domain.stock.gateway.RealtimeStatusChanged;
import com.trade101.domain.stock.gateway.StockTradeReceived;
import com.trade101.global.event.RealtimeEvent;
import com.trade101.global.sse.SseEventPublisher;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import com.trade101.infra.kiwoom.error.KiwoomException;
import com.trade101.infra.kiwoom.support.KiwoomFakeRealtimeServer;
import com.trade101.infra.kiwoom.support.RealtimeFailureDiagnostics;
import com.trade101.infra.kiwoom.support.KiwoomRawRealtimeClient;
import com.trade101.infra.kiwoom.support.KiwoomRealtimeFixtures;
import com.trade101.global.event.EventAudience;
import com.trade101.global.sse.SseConnectionRegistry;
import com.trade101.domain.stock.gateway.PopularSymbols;
import java.util.UUID;
import com.trade101.infra.kiwoom.support.ManualScheduler;
import com.trade101.infra.kiwoom.websocket.PublicRealtimeConnection.State;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class PublicRealtimeReconnectTest {
    private static final String APP_KEY = "service";
    private static final String SECRET = "service-secret-value";
    private static final List<String> SYMBOLS = List.of("005930", "000660");

    private final ManualScheduler scheduler = new ManualScheduler();
    private final List<RealtimeEvent> published = new CopyOnWriteArrayList<>();
    private final ConcurrentLinkedQueue<Supplier<AccessToken>> tokenOverrides = new ConcurrentLinkedQueue<>();
    private final List<AccessToken> issued = new CopyOnWriteArrayList<>();
    private final List<AccessToken> invalidated = new CopyOnWriteArrayList<>();
    private final java.util.concurrent.atomic.AtomicInteger created = new java.util.concurrent.atomic.AtomicInteger();
    private final List<KiwoomWebSocketClient.Events> callbacks = new CopyOnWriteArrayList<>();
    private final List<String> statuses = new CopyOnWriteArrayList<>();
    private KiwoomFakeRealtimeServer server;
    private PublicRealtimeConnection connection;

    @RegisterExtension
    final RealtimeFailureDiagnostics diagnostics =
            new RealtimeFailureDiagnostics(() -> scheduler, () -> server, () -> connection.state());

    @BeforeEach
    void setUp() throws Exception {
        server = new KiwoomFakeRealtimeServer(scheduler);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (connection != null) {
            connection.stop();
            scheduler.runPending();
        }
        server.close();
    }

    @Test
    @DisplayName("복구 중 빈 순위가 되면 기존과 신규 화면 모두 대기하고 재편입은 승인 후 준비된다")
    void rankingChanged_cancelsRecovery_emptyRanking() throws Exception {
        // given
        connection = connection(List.of());
        connection.configureHome(new org.springframework.mock.env.MockEnvironment(),
                new com.trade101.domain.stock.service.MarketSessionService(date -> null));
        connection.rankingChanged(new PopularSymbols(SYMBOLS));
        pump(() -> registrations().size() == 2);
        server.dropAbruptly(APP_KEY);
        awaitReconnectScheduled();
        assertEquals(State.RECOVERING, connection.state());
        statuses.clear();

        // when
        connection.rankingChanged(new PopularSymbols(List.of()));
        connection.streamOpened(new SseConnectionRegistry.Opened(UUID.randomUUID(), EventAudience.service(), null));
        scheduler.runPending();
        scheduler.advance(Duration.ofSeconds(31));

        // then
        assertEquals(1, server.openedConnections(APP_KEY));
        assertEquals(List.of("IDLE:all", "IDLE:new"), statuses);
        connection.rankingChanged(new PopularSymbols(SYMBOLS));
        pump(() -> connection.state() == State.READY);
        assertEquals(List.of("IDLE:all", "IDLE:new", "CONNECTING:all", "READY:all"), statuses);
    }

    @Test
    @DisplayName("빈 순위에서 장 신호를 버리고 재편입 뒤 이전 연결의 신호를 무시한다")
    void rankingChanged_resetsMarket_emptyRanking() throws Exception {
        // given
        var market = new com.trade101.domain.stock.service.MarketSessionService(date -> null);
        connection = connection(List.of());
        connection.configureHome(new org.springframework.mock.env.MockEnvironment(), market);
        connection.rankingChanged(new PopularSymbols(SYMBOLS));
        pump(() -> registrations().size() == 2);
        var signal = tools.jackson.databind.json.JsonMapper.builder().build().readTree("""
                {"trnm":"REAL","data":[{"type":"0s","item":"","values":{"215":"3"}}]}
                """);
        server.sendReal(APP_KEY, signal.toString());
        pump(() -> market.status(Instant.now()).equals("OPEN"));

        // when
        connection.rankingChanged(new PopularSymbols(List.of()));
        pump(() -> connection.state() == State.IDLE);
        var idle = market.status(Instant.now());
        connection.rankingChanged(new PopularSymbols(SYMBOLS));
        pump(() -> registrations().size() == 4);
        callbacks.get(0).real(signal);
        scheduler.runPending();

        // then
        assertEquals("UNKNOWN", idle);
        assertEquals("UNKNOWN", market.status(Instant.now()));
    }

    @Test
    @DisplayName("운영에서는 수동 목록을 무시하고 순위 순서만 바뀌면 재등록하지 않는다")
    void rankingChanged_ignoresManualSymbols_production() throws Exception {
        // given
        connection = connection(List.of("035420"));
        var environment = new org.springframework.mock.env.MockEnvironment();
        environment.setActiveProfiles("prod");
        connection.configureHome(environment);
        connection.start();

        // when
        connection.rankingChanged(new PopularSymbols(SYMBOLS));
        pump(() -> connection.state() == State.READY);
        connection.rankingChanged(new PopularSymbols(List.of("000660", "005930")));
        scheduler.runPending();

        // then
        assertEquals(1, registrations().size());
        assertEquals(java.util.Set.copyOf(SYMBOLS), java.util.Set.copyOf(items(registrations().get(0))));
        assertTrue(connection.delayed().isEmpty());
    }

    @Test
    @DisplayName("등록 한도 밖의 종목은 지연으로 표시하고 편입되면 해제한다")
    void rankingChanged_reportsUnapprovedSymbols_limitReached() throws Exception {
        // given
        connection = connection(List.of(), 1);
        connection.rankingChanged(new PopularSymbols(SYMBOLS));
        pump(() -> connection.state() == State.READY);
        var lag = connection.delayed();

        // when
        connection.rankingChanged(new PopularSymbols(List.of("000660")));
        pump(() -> connection.delayed().isEmpty());

        // then
        assertEquals(List.of("000660"), lag);
        assertEquals(2, registrations().size());
    }

    @Test
    @DisplayName("인기 종목 교체 시 기존 연결에서 그룹을 교체하고 제외된 시세를 버린다")
    void rankingChanged_replacesGroup_stockRemoved() throws Exception {
        // given
        connection = connection(List.of());
        connection.rankingChanged(new PopularSymbols(SYMBOLS));
        pump(() -> connection.state() == State.READY);
        server.sendReal(APP_KEY, KiwoomRealtimeFixtures.message("0B").toString());
        pump(() -> trades() == 1);

        // when
        connection.rankingChanged(new PopularSymbols(List.of("000660")));
        pump(() -> server.registeredStocks(APP_KEY) == 1);

        // then
        assertEquals(1, server.openedConnections(APP_KEY));
        assertEquals("0", registrations().get(1).body().path("refresh").asText());
        assertNull(connection.latest("005930"));
    }

    @Test
    @DisplayName("비정상 종료 뒤 1초 안에 다시 연결하고 설정 종목 전체를 REG 한 번으로 재등록한다")
    void reconnect_reRegistersAllSymbolsOnce_connectionDropped() throws Exception {
        // given
        startReady(SYMBOLS);

        // when
        server.dropAbruptly(APP_KEY);
        Duration delay = awaitReconnectScheduled();
        scheduler.advance(delay);
        pump(() -> connection.state() == State.READY);

        // then
        assertTrue(delay.compareTo(Duration.ofSeconds(1)) <= 0);
        assertEquals(2, server.openedConnections(APP_KEY));
        var registrations = registrations();
        assertEquals(2, registrations.size());
        var last = registrations.get(1);
        assertEquals("1", last.body().path("refresh").asText());
        assertEquals(java.util.Set.copyOf(SYMBOLS), java.util.Set.copyOf(items(last)));
        assertEquals(SYMBOLS.size(), items(last).size());
        assertEquals(2, server.registeredStocks(APP_KEY));
    }

    @Test
    @DisplayName("연속 실패하면 대기 간격이 늘고 복구에 성공하면 다시 처음 간격부터 시작한다")
    void reconnect_backsOffAndResets_failuresThenSuccess() throws Exception {
        // given
        startReady(SYMBOLS);
        IntStream.range(0, 3).forEach(index -> tokenOverrides.add(() -> {
            throw KiwoomException.upstream();
        }));

        // when
        server.dropAbruptly(APP_KEY);
        List<Duration> delays = new ArrayList<>();
        for (int index = 0; index < 4; index++) {
            Duration delay = awaitReconnectScheduled();
            delays.add(delay);
            scheduler.advance(delay);
        }
        pump(() -> connection.state() == State.READY);
        server.dropAbruptly(APP_KEY);
        Duration afterRecovery = awaitReconnectScheduled();

        // then
        assertEquals(List.of(Duration.ofMillis(500), Duration.ofSeconds(1), Duration.ofSeconds(2),
                Duration.ofSeconds(4)), delays);
        assertEquals(Duration.ofMillis(500), afterRecovery);
    }

    @Test
    @DisplayName("서버 시작 때 첫 연결이 일시 장애로 실패해도 다시 시도하고 상태 이벤트는 보내지 않는다")
    void start_retriesWithoutStatusEvent_firstConnectionFailsTemporarily() throws Exception {
        // given
        tokenOverrides.add(() -> {
            throw KiwoomException.upstream();
        });
        connection = connection(SYMBOLS);

        // when
        connection.start();
        Duration delay = awaitReconnectScheduled();
        scheduler.advance(delay);
        pump(() -> connection.state() == State.READY);

        // then
        assertTrue(statuses().isEmpty());
        assertEquals(1, registrations().size());
    }

    @ParameterizedTest
    @ValueSource(ints = {8001, 8002, 8030, 8050})
    @DisplayName("키 오류·IP 미등록이면 다시 시도하지 않고 키·토큰 없이 ERROR로 남긴다")
    void reconnect_givesUpWithErrorLog_credentialRejected(int code, CapturedOutput output) throws Exception {
        // given
        startReady(SYMBOLS);
        tokenOverrides.add(() -> {
            KiwoomException.check(true, code);
            throw new AssertionError();
        });

        // when
        server.dropAbruptly(APP_KEY);
        Duration delay = awaitReconnectScheduled();
        scheduler.advance(delay);
        pump(() -> connection.state() == State.GAVE_UP);
        scheduler.advance(Duration.ofMinutes(5));

        // then
        assertEquals(0, scheduler.pendingCount());
        assertEquals(2, created.get());
        assertTrue(output.getAll().contains("공용 키움 실시간 재연결 중단, 원인 TOKEN_CREDENTIAL_REJECTED"));
        assertTrue(output.getAll().lines().anyMatch(line -> line.contains("ERROR") && line.contains("재연결 중단")));
        assertNoSecrets(output);
    }

    @Test
    @DisplayName("서버 시작 때 첫 연결부터 키 오류면 다시 시도하지 않는다")
    void start_givesUpWithoutRetry_credentialRejectedOnFirstConnection(CapturedOutput output) throws Exception {
        // given
        tokenOverrides.add(() -> {
            KiwoomException.check(true, 8001);
            throw new AssertionError();
        });
        connection = connection(SYMBOLS);

        // when
        connection.start();
        pump(() -> connection.state() == State.GAVE_UP);
        scheduler.advance(Duration.ofMinutes(5));

        // then
        assertEquals(1, created.get());
        assertEquals(0, scheduler.pendingCount());
        assertTrue(statuses().isEmpty());
        assertNoSecrets(output);
    }

    @Test
    @DisplayName("토큰 무효가 아닌 LOGIN 거절이면 다시 시도하지 않는다")
    void reconnect_givesUp_loginRejectedForOtherReason(CapturedOutput output) throws Exception {
        // given
        startReady(SYMBOLS);
        server.rejectNextLogin("1");

        // when
        server.dropAbruptly(APP_KEY);
        scheduler.advance(awaitReconnectScheduled());
        pump(() -> connection.state() == State.GAVE_UP);

        // then
        assertEquals(0, scheduler.pendingCount());
        assertTrue(output.getAll().contains("원인 LOGIN_UNKNOWN"));
        assertNoSecrets(output);
    }

    @Test
    @DisplayName("토큰 무효면 그 토큰을 버리고 새 토큰으로 한 번 더 시도한 뒤 복구한다")
    void reconnect_retriesWithNewToken_tokenInvalidOnce() throws Exception {
        // given
        startReady(SYMBOLS);
        server.rejectNextLogin("8005");

        // when
        server.dropAbruptly(APP_KEY);
        scheduler.advance(awaitReconnectScheduled());
        scheduler.advance(awaitReconnectScheduled());
        pump(() -> connection.state() == State.READY);

        // then
        assertEquals(1, invalidated.size());
        assertSame(issued.get(1), invalidated.get(0));
        assertEquals(3, server.openedConnections(APP_KEY));
    }

    @Test
    @DisplayName("새 토큰도 무효면 중단한다")
    void reconnect_givesUp_newTokenAlsoInvalid() throws Exception {
        // given
        startReady(SYMBOLS);
        server.rejectNextLogin("8005");
        server.rejectNextLogin("8005");

        // when
        server.dropAbruptly(APP_KEY);
        scheduler.advance(awaitReconnectScheduled());
        scheduler.advance(awaitReconnectScheduled());
        pump(() -> connection.state() == State.GAVE_UP);

        // then
        assertEquals(1, invalidated.size());
        assertEquals(0, scheduler.pendingCount());
    }

    @Test
    @DisplayName("재등록이 105110이면 1초 넘게 기다렸다 같은 연결에서 다시 보낸다")
    void register_resendsOnSameConnection_rateLimited() throws Exception {
        // given
        KiwoomRawRealtimeClient.exhaustRegistrations(server, APP_KEY, KiwoomFakeRealtimeServer.RATE_LIMIT);
        connection = connection(SYMBOLS);

        // when
        connection.start();
        pump(() -> registrations().stream().filter(command -> command.connection() == 2).count() == 1);
        // 거절 응답을 처리해 재전송이 예약된 뒤에 시계를 움직여야 1초 경계를 정확히 잰다.
        awaitReconnectScheduled();
        scheduler.advance(Duration.ofMillis(1_099));
        long beforeRetry = registrations().stream().filter(command -> command.connection() == 2).count();
        scheduler.advance(Duration.ofMillis(1));
        pump(() -> connection.state() == State.READY);

        // then
        assertEquals(1, beforeRetry);
        assertEquals(2, registrations().stream().filter(command -> command.connection() == 2).count());
        assertEquals(2, server.openedConnections(APP_KEY));
    }

    @Test
    @DisplayName("재등록이 종목 수 한도로 거절되면 연결을 닫고 다시 연결한다")
    void register_reconnects_limitExceeded() throws Exception {
        // given
        var symbols = IntStream.range(0, KiwoomFakeRealtimeServer.STOCK_LIMIT + 1)
                .mapToObj(index -> String.format("%06d", index)).toList();
        connection = connection(symbols);

        // when
        connection.start();
        Duration delay = awaitReconnectScheduled();

        // then
        assertEquals(Duration.ofMillis(500), delay);
        assertEquals(0, server.openConnections(APP_KEY));
        assertEquals(State.CONNECTING, connection.state());
    }

    @Test
    @DisplayName("재등록 승인 전 시세는 전달하지 않고 끊긴 동안의 시세를 재생하지 않는다")
    void receive_dropsUntilApproved_recovering() throws Exception {
        // given
        startReady(SYMBOLS);
        String trade = KiwoomRealtimeFixtures.message("0B").toString();
        server.dropAbruptly(APP_KEY);
        Duration delay = awaitReconnectScheduled();
        server.delayNextResponse("REG", Duration.ofSeconds(1));

        // when
        scheduler.advance(delay);
        pump(() -> registrations().size() == 2);
        server.sendReal(APP_KEY, trade);
        pumpFor(Duration.ofMillis(200));
        long beforeApproval = trades();
        scheduler.advance(Duration.ofSeconds(1));
        pump(() -> connection.state() == State.READY);
        server.sendReal(APP_KEY, trade);
        pump(() -> trades() == 1);
        pumpFor(Duration.ofMillis(100));

        // then
        assertEquals(0, beforeApproval);
        assertEquals(1, trades());
        assertEquals(List.of(RealtimeStatusChanged.Status.RECOVERING, RealtimeStatusChanged.Status.READY),
                statuses());
    }

    private final List<RealtimeEvent> initial = new CopyOnWriteArrayList<>();

    @Test
    @DisplayName("인기 종목을 구독하고 복구 중 재접속한 화면에는 마지막 수신 이벤트만 전달한다")
    void streamOpened_sendsLatestOnly_recovering() throws Exception {
        // given
        connection = connection(List.of());
        connection.start();
        connection.rankingChanged(new PopularSymbols(SYMBOLS));
        pump(() -> connection.state() == State.READY);
        var gateway = new KiwoomLatestQuoteGateway(connection, null);
        String trade = KiwoomRealtimeFixtures.message("0B").toString();
        server.sendReal(APP_KEY, trade);
        pump(() -> trades() == 1);
        server.sendReal(APP_KEY, trade);
        pump(() -> trades() == 2);
        var last = published.get(published.size() - 1);
        server.dropAbruptly(APP_KEY);
        awaitReconnectScheduled();

        // when
        connection.streamOpened(new SseConnectionRegistry.Opened(UUID.randomUUID(), EventAudience.service(), null));
        scheduler.runPending();

        // then
        assertEquals(last, gateway.find(EventAudience.service(), "005930").orElseThrow());
        assertEquals(List.of(last), initial.stream().filter(e -> e.data() instanceof StockTradeReceived).toList());
    }

    private void startReady(List<String> symbols) throws Exception {
        connection = connection(symbols);
        connection.start();
        pump(() -> connection.state() == State.READY);
    }

    private PublicRealtimeConnection connection(List<String> symbols) {
        return connection(symbols, 200);
    }

    private PublicRealtimeConnection connection(List<String> symbols, int limit) {
        var properties = new KiwoomProperties();
        properties.getRealtime().setMaxStocksPerConnection(limit);
        properties.setRealtimePublicSymbols(symbols);
        var credential = new KiwoomCredential(APP_KEY, SECRET);
        var credentials = mock(KiwoomCredentialProvider.class);
        when(credentials.getServiceCredential()).thenReturn(credential);
        var publisher = mock(SseEventPublisher.class);
        doAnswer(call -> {
            if ("realtime-status".equals(call.getArgument(0))) {
                java.util.Map<?, ?> data = call.getArgument(1);
                statuses.add(data.get("status") + (call.getArgument(2) == null ? ":all" : ":new"));
            }
            return null;
        }).when(publisher).publicState(any(), any(), any());
        doAnswer(invocation -> published.add(invocation.getArgument(0))).when(publisher).publishLive(any());
        doAnswer(invocation -> initial.add(invocation.getArgument(0))).when(publisher).publishToConnection(any(), any());
        var factory = new KiwoomRealtimeClientFactory(null, properties) {
            @Override
            public KiwoomWebSocketClient create(KiwoomCredential used, KiwoomWebSocketClient.Events events) {
                callbacks.add(events);
                created.incrementAndGet();
                return new KiwoomWebSocketClient(HttpClient.newHttpClient(), server.uri(), () -> {
                    var override = tokenOverrides.poll();
                    var token = override != null ? override.get()
                            : new AccessToken(KiwoomFakeRealtimeServer.token(used.appKey()), Instant.now().plusSeconds(600));
                    issued.add(token);
                    return token;
                }, Duration.ofSeconds(2), events);
            }

            @Override
            public void invalidate(KiwoomCredential used, AccessToken rejected) {
                invalidated.add(rejected);
            }
        };
        var pacer = new RealtimeCommandPacer(scheduler::now, scheduler, 5);
        return new PublicRealtimeConnection(credentials, factory, publisher, properties, pacer, scheduler, () -> 0.0);
    }

    private Duration awaitReconnectScheduled() throws InterruptedException {
        return scheduler.awaitNextScheduledDelay(Duration.ofSeconds(5));
    }

    private void pump(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            scheduler.runPending();
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(5);
        }
        fail("조건이 충족되지 않았습니다. 상태 " + connection.state());
    }

    private void pumpFor(Duration duration) throws InterruptedException {
        long deadline = System.nanoTime() + duration.toNanos();
        while (System.nanoTime() < deadline) {
            scheduler.runPending();
            Thread.sleep(5);
        }
    }

    private List<KiwoomFakeRealtimeServer.Command> registrations() {
        return server.commands().stream().filter(command -> "REG".equals(command.operation())).toList();
    }

    private static List<String> items(KiwoomFakeRealtimeServer.Command command) {
        List<String> items = new ArrayList<>();
        command.body().path("data").get(0).path("item").forEach(item -> items.add(item.asText()));
        return items;
    }

    private List<RealtimeStatusChanged.Status> statuses() {
        return published.stream().filter(event -> event.data() instanceof RealtimeStatusChanged)
                .map(event -> ((RealtimeStatusChanged) event.data()).status()).toList();
    }

    private long trades() {
        return published.stream().filter(event -> event.data() instanceof StockTradeReceived).count();
    }

    private void assertNoSecrets(CapturedOutput output) {
        String all = output.getAll();
        assertFalse(all.contains(SECRET));
        assertFalse(all.contains(KiwoomFakeRealtimeServer.token(APP_KEY)));
        issued.forEach(token -> assertFalse(all.contains(token.value())));
    }
}
