package com.trade101.infra.kiwoom.websocket;

import com.trade101.domain.stock.gateway.RealtimeSubscriptionGateway.RequestLifetime;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.sse.SseConnectionRegistry;
import com.trade101.global.sse.SseEventPublisher;
import com.trade101.global.sse.SseMemberStreams;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import com.trade101.infra.kiwoom.support.KiwoomFakeRealtimeServer;
import com.trade101.infra.kiwoom.support.KiwoomRealtimeFixtures;
import com.trade101.infra.kiwoom.support.ManualScheduler;
import com.trade101.infra.kiwoom.websocket.MemberRealtimeConnections.State;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MemberRealtimeLimitTest {
    // 서버 판정이 한 칸이라도 늦으면 가짜 키움 서버가 105118로 거절하도록 두 한도를 같게 둔다.
    private static final int LIMIT = 3;
    private static final long MEMBER = 1;
    private static final String APP_KEY = "alice-key";
    private static final String SAMSUNG = "005930";
    private static final String HYNIX = "000660";
    private static final String NAVER = "035420";
    private static final String KAKAO = "035720";
    private static final String UNKNOWN = "999999";

    private final ManualScheduler scheduler = new ManualScheduler();
    private KiwoomFakeRealtimeServer server;
    private SseConnectionRegistry registry;
    private MemberRealtimeConnections connections;
    private SseMemberStreams.Handle sse;

    @BeforeEach
    void setUp() throws Exception {
        server = new KiwoomFakeRealtimeServer(scheduler, LIMIT);
        registry = SseMemberStreams.registry(scheduler::now);
        connections = connections();
    }

    @AfterEach
    void tearDown() throws Exception {
        connections.stop();
        scheduler.runPending();
        server.close();
    }

    @Test
    @DisplayName("한도에 도달하면 새 종목 구독을 키움에 보내지 않고 거절하며 기존 시세는 계속 전달한다")
    void change_rejectsWithoutRegistration_limitReached() throws Exception {
        // given
        startReady(SAMSUNG, HYNIX, NAVER);
        int before = server.commands().size();

        // when
        var result = settle(change(KAKAO, true));

        // then
        assertLimitExceeded(result);
        assertEquals(before, server.commands().size());
        assertEquals(LIMIT, server.registeredStocks(APP_KEY));
        server.sendReal(APP_KEY, KiwoomRealtimeFixtures.message("0B").toString());
        pump(() -> !sse.events("stock-trade").isEmpty());
        assertTrue(sse.events("stock-trade").get(0).contains(SAMSUNG));
        assertNoKiwoomLimitRejection();
    }

    @Test
    @DisplayName("한도에서 이미 구독한 종목을 다시 요청하면 키움에 보내지 않고 성공한다")
    void change_succeedsWithoutRegistration_alreadySubscribedAtLimit() throws Exception {
        // given
        startReady(SAMSUNG, HYNIX, NAVER);
        int before = server.commands().size();

        // when
        var result = settle(change(HYNIX, true));

        // then
        assertDoesNotThrow(() -> result.get());
        assertEquals(before, server.commands().size());
        assertNoKiwoomLimitRejection();
    }

    @Test
    @DisplayName("한도에서도 구독 해제는 성공한다")
    void change_removesSymbol_limitReached() throws Exception {
        // given
        startReady(SAMSUNG, HYNIX, NAVER);

        // when
        var result = settle(change(SAMSUNG, false));

        // then
        assertDoesNotThrow(() -> result.get());
        assertEquals(LIMIT - 1, server.registeredStocks(APP_KEY));
        assertNoKiwoomLimitRejection();
    }

    @Test
    @DisplayName("계좌 이벤트 00·04는 한도에 세지 않아 한도만큼 종목을 모두 구독할 수 있다")
    void change_acceptsLimitSymbols_accountEventsRegistered() throws Exception {
        // given
        startReady();

        // when
        var results = List.of(settle(change(SAMSUNG, true)), settle(change(HYNIX, true)),
                settle(change(NAVER, true)));

        // then
        results.forEach(result -> assertDoesNotThrow(() -> result.get()));
        assertTrue(server.registeredTypes(APP_KEY).containsAll(Set.of("00", "04")));
        assertEquals(LIMIT, server.registeredStocks(APP_KEY));
        assertNoKiwoomLimitRejection();
    }

    @Test
    @DisplayName("형식만 맞는 없는 종목도 한도 한 칸을 차지하고 해제하면 돌려받는다")
    void change_countsUnknownSymbol_symbolDoesNotExist() throws Exception {
        // given
        startReady(SAMSUNG, HYNIX, UNKNOWN);
        var rejected = settle(change(KAKAO, true));

        // when
        settle(change(UNKNOWN, false)).get();
        var accepted = settle(change(KAKAO, true));

        // then
        assertLimitExceeded(rejected);
        assertDoesNotThrow(() -> accepted.get());
        assertEquals(LIMIT, server.registeredStocks(APP_KEY));
        assertNoKiwoomLimitRejection();
    }

    @Test
    @DisplayName("한도에서 종목을 해제하면 새 종목을 구독할 수 있다")
    void change_acceptsNewSymbol_afterRemoval() throws Exception {
        // given
        startReady(SAMSUNG, HYNIX, NAVER);
        settle(change(SAMSUNG, false)).get();

        // when
        var result = settle(change(KAKAO, true));

        // then
        assertDoesNotThrow(() -> result.get());
        assertEquals(LIMIT, server.registeredStocks(APP_KEY));
        assertNoKiwoomLimitRejection();
    }

    @Test
    @DisplayName("응답을 기다리지 않고 해제와 구독을 연달아 보내도 앞선 해제가 반영돼 구독이 성공한다")
    void change_acceptsQueuedSubscription_precedingRemovalSucceeded() throws Exception {
        // given
        startReady(SAMSUNG, HYNIX, NAVER);
        int before = server.commands().size();

        // when
        var removal = change(SAMSUNG, false);
        var subscription = change(KAKAO, true);
        settle(removal);
        settle(subscription);

        // then
        assertDoesNotThrow(() -> removal.get());
        assertDoesNotThrow(() -> subscription.get());
        var sent = server.commands().subList(before, server.commands().size());
        assertEquals(List.of("REMOVE", "REG"), sent.stream().map(KiwoomFakeRealtimeServer.Command::operation).toList());
        assertNoKiwoomLimitRejection();
    }

    @Test
    @DisplayName("앞선 해제가 키움에서 거절되면 뒤의 새 종목 구독은 한도 초과로 거절된다")
    void change_rejectsQueuedSubscription_precedingRemovalRejected() throws Exception {
        // given
        startReady(SAMSUNG, HYNIX, NAVER);
        server.rejectNextRequest("REMOVE", KiwoomFakeRealtimeServer.GROUP_NOT_FOUND);

        // when
        var removal = change(SAMSUNG, false);
        var subscription = change(KAKAO, true);
        settle(removal);
        settle(subscription);

        // then
        assertError(removal, ErrorCode.KIWOOM_UPSTREAM_ERROR);
        assertLimitExceeded(subscription);
        assertEquals(LIMIT, server.registeredStocks(APP_KEY));
        assertNoKiwoomLimitRejection();
    }

    @Test
    @DisplayName("한 칸 남았을 때 같은 새 종목을 두 번 요청하면 둘 다 성공하고 한 칸만 쓴다")
    void change_countsOnce_sameSymbolRequestedTwice() throws Exception {
        // given
        startReady(SAMSUNG, HYNIX);
        int before = server.commands().size();

        // when
        var first = change(NAVER, true);
        var second = change(NAVER, true);
        settle(first);
        settle(second);

        // then
        assertDoesNotThrow(() -> first.get());
        assertDoesNotThrow(() -> second.get());
        assertEquals(1, server.commands().size() - before);
        assertEquals(LIMIT, server.registeredStocks(APP_KEY));
        assertNoKiwoomLimitRejection();
    }

    @Test
    @DisplayName("한 칸 남았을 때 서로 다른 새 종목 둘을 요청하면 두 번째는 한도 초과로 거절된다")
    void change_rejectsSecondSymbol_oneSlotLeft() throws Exception {
        // given
        startReady(SAMSUNG, HYNIX);

        // when
        var first = change(NAVER, true);
        var second = change(KAKAO, true);
        settle(first);
        settle(second);

        // then
        assertDoesNotThrow(() -> first.get());
        assertLimitExceeded(second);
        assertEquals(LIMIT, server.registeredStocks(APP_KEY));
        assertNoKiwoomLimitRejection();
    }

    @Test
    @DisplayName("서버 판정을 지나친 구독이 키움 한도로 거절되면 502로 응답하고 연결과 기존 구독을 유지한다")
    void change_keepsConnection_kiwoomRejectsLimit() throws Exception {
        // given
        startReady(SAMSUNG);
        server.rejectNextRequest("REG", KiwoomFakeRealtimeServer.GROUP_STOCK_LIMIT);

        // when
        var rejected = settle(change(HYNIX, true));
        var retried = settle(change(HYNIX, true));

        // then
        assertError(rejected, ErrorCode.KIWOOM_UPSTREAM_ERROR);
        assertDoesNotThrow(() -> retried.get());
        assertEquals(State.READY, connections.state(MEMBER));
        assertEquals(1, server.openedConnections(APP_KEY));
        assertEquals(2, server.registeredStocks(APP_KEY));
        assertTrue(sse.statuses().isEmpty());
    }

    @Test
    @DisplayName("한도에 도달했어도 키움 연결이 복구 중이면 409 준비 안 됨이 먼저다")
    void change_reportsNotReadyFirst_recoveringAtLimit() throws Exception {
        // given
        startReady(SAMSUNG, HYNIX, NAVER);
        server.dropAbruptly(APP_KEY);
        pump(() -> connections.state(MEMBER) == State.RECOVERING);

        // when
        var result = change(KAKAO, true);
        pump(result::isDone);

        // then
        assertError(result, ErrorCode.REALTIME_SUBSCRIPTION_NOT_READY);
    }

    @Test
    @DisplayName("한도에 도달했어도 명령 대기열이 32건이면 429 포화가 먼저다")
    void change_reportsBusyFirst_queueFullAtLimit() throws Exception {
        // given
        startReady(SAMSUNG, HYNIX, NAVER);
        server.delayNextResponse("REMOVE", Duration.ofSeconds(10));
        var queued = new ArrayList<CompletableFuture<Void>>();
        queued.add(change(SAMSUNG, false));
        pump(() -> server.commands().stream().anyMatch(command -> "REMOVE".equals(command.operation())));
        for (int index = 1; index < 32; index++) {
            queued.add(change(HYNIX, true));
        }

        // when
        var result = change(KAKAO, true);
        pump(result::isDone);

        // then
        assertError(result, ErrorCode.REALTIME_SUBSCRIPTION_BUSY);
        assertTrue(queued.stream().noneMatch(CompletableFuture::isDone));
    }

    @Test
    @DisplayName("차례를 기다리던 새 종목 구독은 키움 연결이 끊기면 한도와 관계없이 409로 끝난다")
    void change_reportsNotReady_disconnectedBeforeTurn() throws Exception {
        // given
        startReady(SAMSUNG, HYNIX, NAVER);
        server.delayNextResponse("REMOVE", Duration.ofSeconds(10));
        var removal = change(SAMSUNG, false);
        pump(() -> server.commands().stream().anyMatch(command -> "REMOVE".equals(command.operation())));
        var subscription = change(KAKAO, true);

        // when
        server.dropAbruptly(APP_KEY);
        pump(() -> removal.isDone() && subscription.isDone());

        // then
        assertError(removal, ErrorCode.REALTIME_SUBSCRIPTION_NOT_READY);
        assertError(subscription, ErrorCode.REALTIME_SUBSCRIPTION_NOT_READY);
    }

    @Test
    @DisplayName("한도에서 차례를 기다리던 새 종목 구독의 HTTP 요청이 만료되면 한도 초과가 아니라 취소로 끝난다")
    void change_cancelsExpiredRequest_limitReached() throws Exception {
        // given
        startReady(SAMSUNG, HYNIX, NAVER);
        server.rejectNextRequest("REMOVE", KiwoomFakeRealtimeServer.GROUP_NOT_FOUND);
        server.delayNextResponse("REMOVE", Duration.ofSeconds(1));
        var removal = change(SAMSUNG, false);
        pump(() -> server.commands().stream().anyMatch(command -> "REMOVE".equals(command.operation())));
        var lifetime = new RequestLifetime();
        var subscription = connections.change(sse.owner(), KAKAO, true, lifetime).toCompletableFuture();
        pumpFor(Duration.ofMillis(50));
        int before = server.commands().size();

        // when
        lifetime.expire();
        settle(removal);
        settle(subscription);

        // then
        assertError(removal, ErrorCode.KIWOOM_UPSTREAM_ERROR);
        assertTrue(subscription.isCancelled());
        assertEquals(before, server.commands().size());
        assertEquals(LIMIT, server.registeredStocks(APP_KEY));
        assertNoKiwoomLimitRejection();
    }

    private MemberRealtimeConnections connections() {
        var properties = new KiwoomProperties();
        var credentials = mock(KiwoomCredentialProvider.class);
        when(credentials.getServiceCredential()).thenReturn(new KiwoomCredential("service", "service-secret"));
        when(credentials.getMemberCredential(anyLong())).thenReturn(new KiwoomCredential(APP_KEY, "alice-secret",
                new KiwoomCredential.MemberScope(MEMBER, 1), () -> true));
        var factory = new KiwoomRealtimeClientFactory(null, properties) {
            @Override
            public KiwoomWebSocketClient create(KiwoomCredential used, KiwoomWebSocketClient.Events events) {
                return new KiwoomWebSocketClient(HttpClient.newHttpClient(), server.uri(),
                        () -> new AccessToken(KiwoomFakeRealtimeServer.token(used.appKey()),
                                Instant.now().plusSeconds(600)), Duration.ofSeconds(2), events);
            }

            @Override
            public void invalidate(KiwoomCredential used, AccessToken rejected) {
            }
        };
        var publisher = new SseEventPublisher(registry, KiwoomRealtimeFixtures.MAPPER);
        var pacer = new RealtimeCommandPacer(scheduler::now, scheduler, KiwoomFakeRealtimeServer.RATE_LIMIT);
        return new MemberRealtimeConnections(factory, credentials, registry, publisher, pacer, LIMIT, scheduler,
                () -> 0.0);
    }

    private void startReady(String... symbols) throws Exception {
        sse = SseMemberStreams.open(registry, MEMBER, "alice");
        pump(() -> connections.state(MEMBER) == State.READY);
        for (String symbol : symbols) {
            settle(change(symbol, true)).get();
        }
    }

    private CompletableFuture<Void> change(String symbol, boolean subscribed) {
        return connections.change(sse.owner(), symbol, subscribed, new RequestLifetime()).toCompletableFuture();
    }

    /** 초당 5건 허가를 기다리는 요청도 끝나도록 시계를 조금씩 움직이며 결과를 기다린다. */
    private CompletableFuture<Void> settle(CompletableFuture<Void> result) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!result.isDone() && System.nanoTime() < deadline) {
            scheduler.advance(Duration.ofMillis(100));
            pumpFor(Duration.ofMillis(10));
        }
        assertTrue(result.isDone(), "요청이 끝나지 않았습니다. 상태 " + connections.state(MEMBER));
        return result;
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
        fail("조건이 충족되지 않았습니다. 상태 " + connections.state(MEMBER));
    }

    private void pumpFor(Duration duration) throws InterruptedException {
        long deadline = System.nanoTime() + duration.toNanos();
        while (System.nanoTime() < deadline) {
            scheduler.runPending();
            Thread.sleep(2);
        }
    }

    private void assertNoKiwoomLimitRejection() {
        List<String> codes = new ArrayList<>(server.responseCodes());
        assertFalse(codes.contains(KiwoomFakeRealtimeServer.GROUP_STOCK_LIMIT));
        assertFalse(codes.contains(KiwoomFakeRealtimeServer.CONNECTION_STOCK_LIMIT));
    }

    private static void assertLimitExceeded(CompletableFuture<Void> result) {
        assertError(result, ErrorCode.REALTIME_SUBSCRIPTION_LIMIT_EXCEEDED);
    }

    private static void assertError(CompletableFuture<Void> result, ErrorCode expected) {
        var failure = assertThrows(ExecutionException.class, result::get);
        assertEquals(expected, ((BusinessException) failure.getCause()).getErrorCode());
    }
}
