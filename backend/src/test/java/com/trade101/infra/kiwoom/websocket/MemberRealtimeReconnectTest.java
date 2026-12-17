package com.trade101.infra.kiwoom.websocket;

import com.trade101.domain.stock.gateway.RealtimeSubscriptionGateway.RequestLifetime;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.sse.RealtimeMemberLogout;
import com.trade101.global.sse.SseConnectionRegistry;
import com.trade101.global.sse.SseEventPublisher;
import com.trade101.global.sse.SseMemberStreams;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;
import com.trade101.infra.kiwoom.error.KiwoomException;
import com.trade101.infra.kiwoom.support.KiwoomFakeRealtimeServer;
import com.trade101.infra.kiwoom.support.RealtimeFailureDiagnostics;
import com.trade101.infra.kiwoom.support.KiwoomRealtimeFixtures;
import com.trade101.global.event.EventAudience;
import com.trade101.infra.kiwoom.support.ManualScheduler;
import com.trade101.infra.kiwoom.websocket.MemberRealtimeConnections.State;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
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
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class MemberRealtimeReconnectTest {
    private static final long MEMBER = 1;
    private static final String APP_KEY = "alice-key";
    private static final String SECRET = "alice-secret-value";
    private static final String SERVICE_KEY = "service";
    private static final String SAMSUNG = "005930";
    private static final String HYNIX = "000660";
    private static final String NAVER = "035420";

    private final ManualScheduler scheduler = new ManualScheduler();
    private final ConcurrentLinkedQueue<Supplier<AccessToken>> tokenOverrides = new ConcurrentLinkedQueue<>();
    private final List<AccessToken> issued = new CopyOnWriteArrayList<>();
    private final List<AccessToken> invalidated = new CopyOnWriteArrayList<>();
    private final AtomicReference<KiwoomCredential> memberKey = new AtomicReference<>();
    private final AtomicBoolean keyCurrent = new AtomicBoolean(true);
    private KiwoomFakeRealtimeServer server;
    private SseConnectionRegistry registry;
    private MemberRealtimeConnections connections;
    private SseMemberStreams.Handle sse;

    @RegisterExtension
    final RealtimeFailureDiagnostics diagnostics =
            new RealtimeFailureDiagnostics(() -> scheduler, () -> server, () -> connections.state(MEMBER));

    @BeforeEach
    void setUp() throws Exception {
        server = new KiwoomFakeRealtimeServer(scheduler);
        registry = SseMemberStreams.registry(scheduler::now);
        memberKey.set(memberCredential(APP_KEY, 1));
        connections = connections();
    }

    @AfterEach
    void tearDown() throws Exception {
        connections.stop();
        scheduler.runPending();
        server.close();
    }

    @Test
    @DisplayName("회원 화면이 닫혀도 승인된 시세는 유예 동안만 보관하고 전송하지 않는다")
    void receive_retainsOnlyDuringGrace_memberDetached() throws Exception {
        // given
        startReady(SAMSUNG);
        var owner = EventAudience.member(MEMBER);
        var previous = sse;
        previous.disconnect();
        scheduler.runPending();

        // when
        server.sendReal(APP_KEY, KiwoomRealtimeFixtures.message("0B").toString());
        pump(() -> connections.latest(owner, SAMSUNG) != null);
        scheduler.advance(Duration.ofSeconds(29));
        sse = SseMemberStreams.open(registry, MEMBER, "alice");
        scheduler.runPending();
        var quote = connections.latest(owner, SAMSUNG);
        sse.disconnect();
        scheduler.runPending();
        scheduler.advance(Duration.ofSeconds(30));

        // then
        assertNotNull(quote);
        assertEquals(owner, quote.audience());
        assertTrue(previous.events("stock-trade").isEmpty());
        assertTrue(sse.events("stock-trade").isEmpty());
        assertNull(connections.latest(owner, SAMSUNG));
    }

    @Test
    @DisplayName("회원 연결 정리 시 보관한 시세를 버린다")
    void logout_discardsQuotes_memberConnected() throws Exception {
        // given
        startReady(SAMSUNG);
        var gateway = new KiwoomLatestQuoteGateway(null, connections);
        var owner = EventAudience.member(MEMBER);
        server.sendReal(APP_KEY, KiwoomRealtimeFixtures.message("0B").toString());
        pump(() -> gateway.find(owner, SAMSUNG).isPresent());
        boolean isolated = gateway.find(EventAudience.member(MEMBER + 1), SAMSUNG).isEmpty();

        // when
        connections.logout(new RealtimeMemberLogout(sse.owner()));
        pump(() -> connections.state(MEMBER) == null);

        // then
        assertTrue(isolated);
        assertTrue(gateway.find(owner, SAMSUNG).isEmpty());
    }

    @Test
    @DisplayName("승인된 회원의 시세만 조회되고 종목 해제 직후 사라진다")
    void change_discardsMemberQuote_unsubscribed() throws Exception {
        // given
        startReady(SAMSUNG);
        var gateway = new KiwoomLatestQuoteGateway(null, connections);
        var owner = EventAudience.member(MEMBER);
        server.sendReal(APP_KEY, KiwoomRealtimeFixtures.message("0B").toString());
        pump(() -> gateway.find(owner, SAMSUNG).isPresent());
        var quote = gateway.find(owner, SAMSUNG).orElseThrow();

        // when
        var result = connections.change(sse.owner(), SAMSUNG, false, new RequestLifetime()).toCompletableFuture();
        pump(result::isDone);
        result.join();

        // then
        assertEquals(owner, quote.audience());
        assertTrue(gateway.find(owner, SAMSUNG).isEmpty());
        assertTrue(gateway.find(EventAudience.member(MEMBER + 1), SAMSUNG).isEmpty());
    }

    @Test
    @DisplayName("강제 단절 뒤 00 → 04 → 종목 묶음 REG 한 번 순서로 끊기기 전 구독을 복원한다")
    void reconnect_restoresAccountThenSymbolBatch_connectionDropped() throws Exception {
        // given
        startReady(SAMSUNG, HYNIX);

        // when
        int before = server.commands().size();
        server.dropAbruptly(APP_KEY);
        reconnect();

        // then
        var restored = registrations(before);
        assertEquals(3, restored.size());
        assertEquals(List.of("00"), types(restored.get(0)));
        assertEquals(List.of("04"), types(restored.get(1)));
        assertEquals(Set.of(SAMSUNG, HYNIX), Set.copyOf(items(restored.get(2))));
        assertEquals("1", restored.get(2).body().path("refresh").asText());
        assertEquals(2, server.registeredStocks(APP_KEY));
        assertEquals(List.of("RECOVERING", "READY"), sse.statuses());
        assertFalse(sse.closedByServer());
    }

    @Test
    @DisplayName("키움이 연결을 정상 종료해도 회원 SSE를 유지한 채 원하는 구독으로 다시 연결한다")
    void reconnect_restoresDesiredSymbols_remoteClosedNormally() throws Exception {
        // given
        startReady(SAMSUNG);

        // when
        server.closeNormally(APP_KEY);
        reconnect();

        // then
        assertEquals(2, server.openedConnections(APP_KEY));
        assertEquals(1, server.registeredStocks(APP_KEY));
        assertEquals(List.of("RECOVERING", "READY"), sse.statuses());
        assertFalse(sse.closedByServer());
    }

    @Test
    @DisplayName("종목 묶음 승인 전에는 READY가 아니지만 이미 승인된 계좌 이벤트는 바로 전달한다")
    void reconnect_deliversAccountEventsBeforeReady_symbolBatchPending() throws Exception {
        // given
        startReady(SAMSUNG);
        server.dropAbruptly(APP_KEY);
        Duration delay = awaitScheduled();

        // when
        // 시작 REG 3건과 재연결 00·04로 1초 창이 차서 종목 묶음은 조절기 허가를 기다린다.
        scheduler.advance(delay);
        pump(() -> server.registeredTypes(APP_KEY).contains("04"));
        server.sendReal(APP_KEY, KiwoomRealtimeFixtures.message("04").toString());
        server.sendReal(APP_KEY, KiwoomRealtimeFixtures.message("0B").toString());
        pump(() -> !sse.events("holding-update").isEmpty());
        State pending = connections.state(MEMBER);
        scheduler.advance(Duration.ofSeconds(1).minus(delay));
        pump(() -> connections.state(MEMBER) == State.READY);

        // then
        assertEquals(State.RECOVERING, pending);
        assertTrue(sse.events("stock-trade").isEmpty());
        assertEquals(List.of("RECOVERING", "READY"), sse.statuses());
    }

    @Test
    @DisplayName("원하는 종목이 없으면 04 승인 뒤 READY가 되고 종목 REG를 보내지 않는다")
    void reconnect_readyAfterHoldingRegistration_noDesiredSymbols() throws Exception {
        // given
        startReady();

        // when
        int before = server.commands().size();
        server.dropAbruptly(APP_KEY);
        reconnect();

        // then
        assertEquals(List.of(List.of("00"), List.of("04")),
                registrations(before).stream().map(MemberRealtimeReconnectTest::types).toList());
        assertEquals(List.of("RECOVERING", "READY"), sse.statuses());
    }

    @Test
    @DisplayName("회원 첫 연결이 실패하면 수신 불가를 보내고 회원 SSE를 닫는다")
    void start_closesMemberSse_firstConnectionFails() throws Exception {
        // given
        tokenOverrides.add(() -> {
            throw KiwoomException.upstream();
        });

        // when
        sse = SseMemberStreams.open(registry, MEMBER, "alice");
        pump(sse::closedByServer);
        scheduler.advance(Duration.ofMinutes(1));

        // then
        assertNull(connections.state(MEMBER));
        assertEquals(0, server.openedConnections(APP_KEY));
        assertEquals(List.of("UNAVAILABLE"), sse.statuses());
    }

    @Test
    @DisplayName("종목 재등록이 105110이면 1초 넘게 기다려 다시 보내고 그 전에는 시세를 전달하지 않는다")
    void reconnect_resendsSymbolBatchAfterWait_rateLimited() throws Exception {
        // given
        startReady(SAMSUNG);
        server.dropAbruptly(APP_KEY);
        Duration delay = awaitScheduled();
        scheduler.advance(delay);
        pump(() -> server.registeredTypes(APP_KEY).contains("04"));
        server.rejectNextRequest("REG", KiwoomFakeRealtimeServer.RATE_EXCEEDED);

        // when
        int before = server.commands().size();
        scheduler.advance(Duration.ofSeconds(1).minus(delay));
        pump(() -> registrations(before).size() == 1);
        // 거절 응답을 처리해 재전송이 예약된 뒤에 시계를 움직여야 1초 경계를 정확히 잰다.
        pump(() -> Duration.ofMillis(1_100).equals(scheduler.nextDelay()));
        server.sendReal(APP_KEY, KiwoomRealtimeFixtures.message("0B").toString());
        pumpFor(Duration.ofMillis(100));
        int tradesBeforeApproval = sse.events("stock-trade").size();
        scheduler.advance(Duration.ofMillis(1_099));
        int sentBeforeWait = registrations(before).size();
        scheduler.advance(Duration.ofMillis(1));
        pump(() -> connections.state(MEMBER) == State.READY);
        server.sendReal(APP_KEY, KiwoomRealtimeFixtures.message("0B").toString());
        pump(() -> !sse.events("stock-trade").isEmpty());

        // then
        assertEquals(0, tradesBeforeApproval);
        assertEquals(1, sentBeforeWait);
        assertEquals(2, registrations(before).size());
        assertEquals(2, server.openedConnections(APP_KEY));
        assertEquals(1, server.registeredStocks(APP_KEY));
    }

    @ParameterizedTest
    @ValueSource(strings = {KiwoomFakeRealtimeServer.GROUP_STOCK_LIMIT, KiwoomFakeRealtimeServer.CONNECTION_STOCK_LIMIT})
    @DisplayName("종목 묶음 재등록이 종목 수 한도로 거절되면 SSE를 유지한 채 연결을 닫고 다시 연결해 복원한다")
    void reconnect_reopensConnection_symbolBatchLimitExceeded(String code, CapturedOutput output) throws Exception {
        // given
        startReady(SAMSUNG);
        server.dropAbruptly(APP_KEY);
        Duration delay = awaitScheduled();
        scheduler.advance(delay);
        pump(() -> server.registeredTypes(APP_KEY).contains("04"));
        server.rejectNextRequest("REG", code);

        // when
        awaitReady();

        // then
        assertEquals(3, server.openedConnections(APP_KEY));
        assertEquals(1, server.registeredStocks(APP_KEY));
        assertFalse(sse.closedByServer());
        assertTrue(output.getAll().contains("회원 1 키움 실시간 종목 수 한도 거절, 현재 종목 1개"));
        assertNoSecrets(output);
        assertEquals(List.of("RECOVERING", "READY"), sse.statuses());
    }

    @Test
    @DisplayName("재연결 LOGIN이 토큰 무효가 아닌 이유로 거절되면 다시 시도하지 않고 회원 SSE를 닫는다")
    void reconnect_closesSse_loginRejectedOtherwise() throws Exception {
        // given
        startReady(SAMSUNG);
        server.rejectNextLogin("1");

        // when
        server.dropAbruptly(APP_KEY);
        scheduler.advance(awaitScheduled());
        pump(sse::closedByServer);
        scheduler.advance(Duration.ofMinutes(1));

        // then
        assertNull(connections.state(MEMBER));
        assertEquals(2, server.openedConnections(APP_KEY));
    }

    @Test
    @DisplayName("계좌 재등록이 요청 횟수 초과가 아닌 이유로 거절되면 재연결을 멈추고 회원 SSE를 닫는다")
    void reconnect_givesUpAndClosesSse_accountRegistrationRejected(CapturedOutput output) throws Exception {
        // given
        startReady(SAMSUNG);
        server.rejectNextRequest("REG", "1");

        // when
        server.dropAbruptly(APP_KEY);
        scheduler.advance(awaitScheduled());
        pump(sse::closedByServer);
        scheduler.advance(Duration.ofMinutes(1));

        // then
        assertNull(connections.state(MEMBER));
        assertEquals(2, server.openedConnections(APP_KEY));
        assertEquals(List.of("RECOVERING", "UNAVAILABLE"), sse.statuses());
        assertTrue(output.getAll().contains("회원 1 키움 실시간 재연결 중단, 원인 ACCOUNT_REJECTED"));
        assertNoSecrets(output);
    }

    @ParameterizedTest
    @ValueSource(ints = {8001, 8002, 8030, 8050})
    @DisplayName("재연결 중 키 오류·IP 미등록이면 다시 시도하지 않고 회원 SSE를 닫는다")
    void reconnect_closesSse_credentialRejected(int code, CapturedOutput output) throws Exception {
        // given
        startReady(SAMSUNG);
        tokenOverrides.add(() -> {
            KiwoomException.check(true, code);
            throw new AssertionError();
        });

        // when
        server.dropAbruptly(APP_KEY);
        scheduler.advance(awaitScheduled());
        pump(sse::closedByServer);
        scheduler.advance(Duration.ofMinutes(1));

        // then
        assertNull(connections.state(MEMBER));
        assertEquals(1, server.openedConnections(APP_KEY));
        assertTrue(output.getAll().contains("회원 1 키움 실시간 재연결 중단, 원인 TOKEN_CREDENTIAL_REJECTED"));
        assertNoSecrets(output);
    }

    @Test
    @DisplayName("재연결 LOGIN이 토큰 무효면 그 토큰을 버리고 한 번 더 시도해 복원하고 SSE는 유지한다")
    void reconnect_retriesWithNewToken_tokenInvalid() throws Exception {
        // given
        startReady(SAMSUNG);
        server.rejectNextLogin("8005");

        // when
        server.dropAbruptly(APP_KEY);
        scheduler.advance(awaitScheduled());
        Duration retry = awaitScheduled();
        scheduler.advance(retry);
        pump(() -> connections.state(MEMBER) == State.READY);

        // then
        assertEquals(1, invalidated.size());
        assertSame(issued.get(1), invalidated.get(0));
        assertFalse(sse.closedByServer());
        assertEquals(1, server.registeredStocks(APP_KEY));
    }

    @Test
    @DisplayName("새 토큰도 무효면 재연결을 멈추고 회원 SSE를 닫는다")
    void reconnect_closesSse_newTokenAlsoInvalid() throws Exception {
        // given
        startReady(SAMSUNG);
        server.rejectNextLogin("8005");
        server.rejectNextLogin("8005");

        // when
        server.dropAbruptly(APP_KEY);
        scheduler.advance(awaitScheduled());
        scheduler.advance(awaitScheduled());
        pump(sse::closedByServer);

        // then
        assertNull(connections.state(MEMBER));
        assertEquals(3, server.openedConnections(APP_KEY));
    }

    @Test
    @DisplayName("복구 중 구독·해제는 409이고 원하는 목록을 바꾸지 않아 해제 요청했던 종목도 다시 등록한다")
    void change_rejectedWithoutChangingDesired_recovering() throws Exception {
        // given
        startReady(SAMSUNG);
        server.dropAbruptly(APP_KEY);
        Duration delay = awaitScheduled();

        // when
        var subscribe = connections.change(sse.owner(), HYNIX, true, new RequestLifetime());
        var unsubscribe = connections.change(sse.owner(), SAMSUNG, false, new RequestLifetime());
        pump(() -> subscribe.toCompletableFuture().isDone() && unsubscribe.toCompletableFuture().isDone());
        int before = server.commands().size();
        scheduler.advance(delay);
        awaitReady();

        // then
        assertNotReady(subscribe.toCompletableFuture());
        assertNotReady(unsubscribe.toCompletableFuture());
        assertEquals(List.of(SAMSUNG), items(registrations(before).get(2)));
    }

    @Test
    @DisplayName("REG를 보낸 직후 끊기면 그 요청은 502가 아닌 409이고 그 종목은 재등록하지도 전달하지도 않는다")
    void change_failsNotReady_disconnectedAfterSend() throws Exception {
        // given
        startReady(SAMSUNG);
        server.ignoreNextResponse("REG");
        var pending = connections.change(sse.owner(), HYNIX, true, new RequestLifetime());
        pump(() -> server.commands().stream().anyMatch(command -> "REG".equals(command.operation())
                && items(command).contains(HYNIX)));

        // when
        int before = server.commands().size();
        server.dropAbruptly(APP_KEY);
        pump(() -> pending.toCompletableFuture().isDone());
        scheduler.advance(awaitScheduled());
        awaitReady();
        server.sendReal(APP_KEY, KiwoomRealtimeFixtures.message("0B").toString().replace(SAMSUNG, HYNIX));
        server.sendReal(APP_KEY, KiwoomRealtimeFixtures.message("0B").toString());
        pump(() -> !sse.events("stock-trade").isEmpty());

        // then
        assertNotReady(pending.toCompletableFuture());
        assertEquals(List.of(SAMSUNG), items(registrations(before).get(2)));
        assertEquals(1, sse.events("stock-trade").size());
        assertTrue(sse.events("stock-trade").get(0).contains(SAMSUNG));
    }

    @Test
    @DisplayName("끊기기 전에 받은 성공 응답은 반영하고 이미 만료된 요청의 결과는 바꾸지 않는다")
    void change_keepsSuccessAndExpiredResult_disconnected() throws Exception {
        // given
        startReady(SAMSUNG);
        connections.change(sse.owner(), HYNIX, true, new RequestLifetime());
        connections.change(sse.owner(), NAVER, true, new RequestLifetime());
        pump(() -> server.registeredStocks(APP_KEY) == 3);
        // 시작 REG 3건과 구독 2건이 1초 창을 채워 다음 요청은 허가를 기다린다.
        var lifetime = new RequestLifetime();
        var expired = connections.change(sse.owner(), "373220", true, lifetime);
        pumpFor(Duration.ofMillis(100));
        lifetime.expire();

        // when
        int before = server.commands().size();
        server.dropAbruptly(APP_KEY);
        pump(() -> expired.toCompletableFuture().isDone());
        scheduler.advance(awaitScheduled());
        awaitReady();

        // then
        assertTrue(expired.toCompletableFuture().isCancelled());
        var batch = registrations(before).get(2);
        assertEquals(Set.of(SAMSUNG, HYNIX, NAVER), Set.copyOf(items(batch)));
    }

    @Test
    @DisplayName("복구 중 로그아웃하면 예약 재연결을 취소하고 늦게 온 결과가 연결을 되살리지 않는다")
    void logout_cancelsRecovery_recovering() throws Exception {
        // given
        startReady(SAMSUNG);
        server.dropAbruptly(APP_KEY);
        Duration delay = awaitScheduled();
        server.delayNextResponse("LOGIN", Duration.ofSeconds(1));
        scheduler.advance(delay);
        pump(() -> server.openedConnections(APP_KEY) == 2);

        // when
        connections.logout(new RealtimeMemberLogout(sse.owner()));
        pump(() -> connections.state(MEMBER) == null);
        scheduler.advance(Duration.ofSeconds(1));
        pumpFor(Duration.ofMillis(200));
        scheduler.advance(Duration.ofMinutes(1));

        // then
        assertNull(connections.state(MEMBER));
        assertEquals(2, server.openedConnections(APP_KEY));
        assertEquals(0, server.openConnections(APP_KEY));
        assertEquals(0, server.registeredStocks(APP_KEY));
    }

    @Test
    @DisplayName("복구 중 SSE가 끊긴 채 30초가 지나면 연결을 정리하고 다시 연결하지 않는다")
    void expire_stopsRecovery_graceElapsed() throws Exception {
        // given
        startReady(SAMSUNG);
        failTokens(20);
        server.dropAbruptly(APP_KEY);
        awaitScheduled();
        sse.disconnect();

        // when
        elapse(Duration.ofSeconds(30));
        pump(() -> connections.state(MEMBER) == null);
        int opened = server.openedConnections(APP_KEY);
        tokenOverrides.clear();
        elapse(Duration.ofMinutes(1));

        // then
        assertNull(connections.state(MEMBER));
        assertEquals(opened, server.openedConnections(APP_KEY));
        assertEquals(0, scheduler.pendingCount());
    }

    @ParameterizedTest
    @ValueSource(strings = {"replaced", "deleted", "service"})
    @DisplayName("복구 중 키가 바뀌거나 지워지거나 공용 앱키와 같아지면 이전 키로 LOGIN하지 않고 SSE를 닫는다")
    void reconnect_closesSse_memberKeyChanged(String change) throws Exception {
        // given
        startReady(SAMSUNG);
        server.sendReal(APP_KEY, KiwoomRealtimeFixtures.message("0B").toString());
        pump(() -> connections.latest(EventAudience.member(MEMBER), SAMSUNG) != null);
        server.dropAbruptly(APP_KEY);
        Duration delay = awaitScheduled();
        switch (change) {
            case "replaced" -> memberKey.set(memberCredential("alice-new-key", 2));
            case "deleted" -> memberKey.set(null);
            default -> memberKey.set(memberCredential(SERVICE_KEY, 2));
        }
        keyCurrent.set(false);

        // when
        scheduler.advance(delay);
        pump(sse::closedByServer);
        scheduler.advance(Duration.ofMinutes(1));

        // then
        assertNull(connections.latest(EventAudience.member(MEMBER), SAMSUNG));
        assertNull(connections.state(MEMBER));
        assertEquals(1, server.openedConnections(APP_KEY));
        assertEquals(0, server.openedConnections("alice-new-key"));
        assertEquals(0, server.openedConnections(SERVICE_KEY));
    }

    @Test
    @DisplayName("복구 중 SSE가 29초 만에 다시 열리면 복구 중 연결과 원하는 목록을 이어받고 RECOVERING을 한 번 받는다")
    void attach_inheritsRecovery_reopenedWithinGrace() throws Exception {
        // given
        startReady(SAMSUNG, HYNIX);
        failTokens(20);
        server.dropAbruptly(APP_KEY);
        awaitScheduled();
        var previous = sse;
        previous.disconnect();
        elapse(Duration.ofSeconds(29));

        // when
        sse = SseMemberStreams.open(registry, MEMBER, "alice");
        pump(() -> sse.statuses().size() == 1);
        tokenOverrides.clear();
        int before = server.commands().size();
        elapse(Duration.ofSeconds(30));
        pump(() -> connections.state(MEMBER) == State.READY);

        // then
        assertEquals(List.of("RECOVERING", "READY"), sse.statuses());
        assertEquals(List.of("RECOVERING"), previous.statuses());
        assertEquals(Set.of(SAMSUNG, HYNIX), Set.copyOf(items(registrations(before).get(2))));
        assertFalse(sse.closedByServer());
    }

    @Test
    @DisplayName("복구 중 SSE가 30초 정각에 다시 열리면 이전 연결을 정리하고 빈 목록으로 새로 시작한다")
    void attach_startsFresh_reopenedAtGraceBoundary() throws Exception {
        // given
        startReady(SAMSUNG);
        failTokens(20);
        server.dropAbruptly(APP_KEY);
        awaitScheduled();
        sse.disconnect();
        elapse(Duration.ofSeconds(30));
        pump(() -> connections.state(MEMBER) == null);
        tokenOverrides.clear();

        // when
        int before = server.commands().size();
        sse = SseMemberStreams.open(registry, MEMBER, "alice");
        pump(() -> connections.state(MEMBER) == State.READY);

        // then
        assertEquals(2, registrations(before).size());
        assertTrue(sse.statuses().isEmpty());
    }

    @Test
    @DisplayName("재연결 직후 재등록과 새 구독이 몰려도 같은 앱키 REG는 1초에 5건을 넘지 않는다")
    void reconnect_paceRegistrations_burstAfterRecovery() throws Exception {
        // given
        startReady(SAMSUNG, HYNIX, NAVER);
        server.dropAbruptly(APP_KEY);

        // when
        reconnect();
        var burst = IntStream.range(0, 8)
                .mapToObj(index -> connections.change(sse.owner(), String.format("%06d", 100_000 + index), true,
                        new RequestLifetime()).toCompletableFuture())
                .toList();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (burst.stream().anyMatch(result -> !result.isDone()) && System.nanoTime() < deadline) {
            scheduler.advance(Duration.ofMillis(100));
            pumpFor(Duration.ofMillis(10));
        }

        // then
        burst.forEach(result -> assertDoesNotThrow(() -> result.get(1, TimeUnit.SECONDS)));
        var sentAt = server.commands().stream().filter(command -> "REG".equals(command.operation()))
                .mapToLong(KiwoomFakeRealtimeServer.Command::receivedAt).sorted().toArray();
        // 가짜 서버는 도착 시각을 기록하므로, 시계를 한 칸(100ms) 움직이는 사이에 도착한 명령만큼 오차를 둔다.
        long window = TimeUnit.SECONDS.toNanos(1) - TimeUnit.MILLISECONDS.toNanos(100);
        for (int index = KiwoomFakeRealtimeServer.RATE_LIMIT; index < sentAt.length; index++) {
            assertTrue(sentAt[index] - sentAt[index - KiwoomFakeRealtimeServer.RATE_LIMIT] >= window);
        }
        assertTrue(server.commands().stream().noneMatch(command -> "REG".equals(command.operation())
                && command.connection() > 2));
    }

    private MemberRealtimeConnections connections() {
        var properties = new KiwoomProperties();
        var credentials = mock(KiwoomCredentialProvider.class);
        when(credentials.getServiceCredential()).thenReturn(new KiwoomCredential(SERVICE_KEY, "service-secret"));
        when(credentials.getMemberCredential(anyLong())).thenAnswer(invocation -> {
            var credential = memberKey.get();
            if (credential == null) {
                throw new KiwoomCredentialNotFoundException();
            }
            return credential;
        });
        var factory = new KiwoomRealtimeClientFactory(null, properties) {
            @Override
            public KiwoomWebSocketClient create(KiwoomCredential used, KiwoomWebSocketClient.Events events) {
                return new KiwoomWebSocketClient(HttpClient.newHttpClient(), server.uri(), () -> {
                    var override = tokenOverrides.poll();
                    var token = override != null ? override.get()
                            : new AccessToken(KiwoomFakeRealtimeServer.token(used.appKey()),
                            Instant.now().plusSeconds(600));
                    issued.add(token);
                    return token;
                }, Duration.ofSeconds(2), events);
            }

            @Override
            public void invalidate(KiwoomCredential used, AccessToken rejected) {
                invalidated.add(rejected);
            }
        };
        var publisher = new SseEventPublisher(registry, KiwoomRealtimeFixtures.MAPPER);
        var pacer = new RealtimeCommandPacer(scheduler::now, scheduler, KiwoomFakeRealtimeServer.RATE_LIMIT);
        return new MemberRealtimeConnections(factory, credentials, registry, publisher, pacer,
                KiwoomFakeRealtimeServer.STOCK_LIMIT, scheduler, () -> 0.0);
    }

    private KiwoomCredential memberCredential(String appKey, long version) {
        return new KiwoomCredential(appKey, SECRET, new KiwoomCredential.MemberScope(MEMBER, version),
                keyCurrent::get);
    }

    private void startReady(String... symbols) throws Exception {
        sse = SseMemberStreams.open(registry, MEMBER, "alice");
        pump(() -> connections.state(MEMBER) == State.READY);
        for (String symbol : symbols) {
            var result = connections.change(sse.owner(), symbol, true, new RequestLifetime()).toCompletableFuture();
            pump(result::isDone);
            result.get();
        }
    }

    private void reconnect() throws InterruptedException {
        scheduler.advance(awaitScheduled());
        awaitReady();
    }

    /** 조절기 허가를 기다리는 재등록이 나갈 수 있게 시계를 조금씩 움직이며 READY를 기다린다. */
    private void awaitReady() throws InterruptedException {
        for (int step = 0; step < 100; step++) {
            pumpFor(Duration.ofMillis(20));
            if (connections.state(MEMBER) == State.READY) {
                return;
            }
            scheduler.advance(Duration.ofMillis(100));
        }
        fail("READY가 되지 않았습니다. 상태 " + connections.state(MEMBER));
    }

    private void failTokens(int count) {
        IntStream.range(0, count).forEach(index -> tokenOverrides.add(() -> {
            throw KiwoomException.upstream();
        }));
    }

    private Duration awaitScheduled() throws InterruptedException {
        return scheduler.awaitNextScheduledDelay(Duration.ofSeconds(5));
    }

    /** 실제 스레드의 콜백이 끼어들 수 있게 시계를 조금씩 움직인다. */
    private void elapse(Duration duration) throws InterruptedException {
        long steps = duration.toMillis() / 100;
        for (long step = 0; step < steps; step++) {
            scheduler.advance(Duration.ofMillis(100));
            pumpFor(Duration.ofMillis(3));
        }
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

    private List<KiwoomFakeRealtimeServer.Command> registrations(int after) {
        var commands = server.commands();
        return commands.subList(after, commands.size()).stream()
                .filter(command -> "REG".equals(command.operation()))
                .toList();
    }

    private static List<String> items(KiwoomFakeRealtimeServer.Command command) {
        List<String> items = new ArrayList<>();
        command.body().path("data").get(0).path("item").forEach(item -> items.add(item.asText()));
        return items;
    }

    private static List<String> types(KiwoomFakeRealtimeServer.Command command) {
        List<String> types = new ArrayList<>();
        command.body().path("data").get(0).path("type").forEach(type -> types.add(type.asText()));
        return types;
    }

    private static void assertNotReady(CompletableFuture<Void> result) {
        var failure = assertThrows(ExecutionException.class, result::get);
        assertEquals(ErrorCode.REALTIME_SUBSCRIPTION_NOT_READY, ((BusinessException) failure.getCause()).getErrorCode());
    }

    private void assertNoSecrets(CapturedOutput output) {
        String all = output.getAll();
        assertFalse(all.contains(SECRET));
        assertFalse(all.contains(APP_KEY));
        issued.forEach(token -> assertFalse(all.contains(token.value())));
    }
}
