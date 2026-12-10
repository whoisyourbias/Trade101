package com.trade101.infra.kiwoom.websocket;

import com.trade101.global.sse.SseEventPublisher;
import com.trade101.global.sse.SseMemberStreams;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import com.trade101.infra.kiwoom.support.KiwoomFakeRealtimeServer;
import com.trade101.infra.kiwoom.support.KiwoomRealtimeFixtures;
import com.trade101.infra.kiwoom.support.ManualScheduler;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;

import static com.trade101.infra.kiwoom.websocket.KiwoomWebSocketClientTest.await;
import static com.trade101.infra.kiwoom.websocket.KiwoomWebSocketClientTest.request;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class KiwoomWebSocketPrivacyTest {
    private static final List<String> SECRETS = List.of(
            "appkey-PRIVATE", "secret-PRIVATE", "token-PRIVATE", "account-PRIVATE");
    private static final String PRIVATE_MESSAGE = String.join(" ", SECRETS);

    @ParameterizedTest
    @ValueSource(strings = {"REG", "REMOVE"})
    @DisplayName("등록·해제 오류 원문의 키·토큰·계좌정보는 예외와 실패 이벤트 및 출력에 노출하지 않는다")
    void registerAndRemove_redactDiagnostics_remoteErrorContainsSecrets(
            String operation, CapturedOutput output) throws Exception {
        // given
        String response = "{\"trnm\":\"" + operation + "\",\"return_code\":1,\"return_msg\":\""
                + PRIVATE_MESSAGE + "\"}";
        try (var fixture = new WebSocketTestServer((peer, text) -> peer.send(response))) {
            fixture.connect();

            // when
            var result = request(fixture.client, operation);

            // then
            var error = assertThrows(ExecutionException.class, () -> await(result));
            var event = fixture.events.failures.poll(3, TimeUnit.SECONDS);
            assertNotNull(event);
            assertNull(error.getCause().getCause());
            assertPrivate(stackTrace(error) + stackTrace(event) + fixture.events.diagnostics + output, response);
        }
    }

    @Test
    @DisplayName("잘못된 JSON 원문을 노출하지 않고 같은 연결의 정상 이벤트와 구독 응답을 처리한다")
    void register_redactDiagnostics_malformedResponseContainsSecrets(CapturedOutput output) throws Exception {
        // given
        String malformed = "{\"trnm\": " + PRIVATE_MESSAGE;
        String real = "{\"trnm\":\"REAL\",\"data\":[]}";
        try (var fixture = new WebSocketTestServer((peer, text) -> {
            peer.send(malformed);
            peer.send(real);
            peer.send("{\"trnm\":\"REG\",\"return_code\":0}");
        })) {
            fixture.connect();

            // when
            await(request(fixture.client, "REG"));

            // then
            var event = fixture.events.real.poll();
            assertNotNull(event);
            assertEquals("REAL", event.path("trnm").asText());
            assertTrue(fixture.events.real.isEmpty());
            assertTrue(fixture.events.failures.isEmpty());
            assertTrue(fixture.events.closed.isEmpty());
            assertPrivate(event + " " + fixture.events.diagnostics + " " + output, malformed);
        }
    }

    @Test
    @DisplayName("원격 종료 사유의 민감정보는 요청 예외나 종료 이벤트 및 출력에 노출하지 않는다")
    void close_redactDiagnostics_remoteCloseReasonContainsSecrets(CapturedOutput output) throws Exception {
        // given
        try (var fixture = new WebSocketTestServer((peer, text) -> {})) {
            fixture.connect();
            var result = request(fixture.client, "REG");
            assertNotNull(fixture.requests.poll(3, TimeUnit.SECONDS));

            // when
            fixture.peer.get().close(1000, PRIVATE_MESSAGE);

            // then
            var error = assertThrows(ExecutionException.class, () -> await(result));
            assertEquals(1000, fixture.events.closed.poll(3, TimeUnit.SECONDS));
            assertNull(error.getCause().getCause());
            assertTrue(fixture.events.failures.isEmpty());
            assertPrivate(stackTrace(error) + fixture.events.diagnostics + output, PRIVATE_MESSAGE);
        }
    }

    @Test
    @DisplayName("핸드셰이크 실패 응답과 접속 주소에 포함된 민감정보는 진단에 노출하지 않는다")
    void connect_redactDiagnostics_handshakeFailureContainsSecrets(CapturedOutput output) throws Exception {
        // given
        try (var server = new MockWebServer()) {
            server.enqueue(new MockResponse().setResponseCode(401).setBody(PRIVATE_MESSAGE));
            var events = new WebSocketTestServer.RecordedEvents();
            String path = "/api/websocket?token=token-PRIVATE&account=account-PRIVATE";
            URI uri = URI.create(server.url(path).toString().replace("http:", "ws:"));
            try (var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), uri, WebSocketTestServer::token,
                    Duration.ofSeconds(2), events)) {
                // when
                var result = client.connect();

                // then
                var error = assertThrows(ExecutionException.class, () -> await(result));
                var event = events.failures.poll(3, TimeUnit.SECONDS);
                assertNotNull(event);
                assertNull(error.getCause().getCause());
                assertPrivate(stackTrace(error) + stackTrace(event) + events.diagnostics + output, PRIVATE_MESSAGE);
            }
        }
    }

    @Test
    @DisplayName("재연결 로그는 키움 거절 원문과 키·토큰 없이 연결 종류와 실패 분류만 남긴다")
    void reconnect_logsClassificationOnly_rejectionsContainSecrets(CapturedOutput output) throws Exception {
        // given
        var scheduler = new ManualScheduler();
        try (var server = new KiwoomFakeRealtimeServer(scheduler)) {
            server.rejectionMessage(PRIVATE_MESSAGE);
            var serviceKey = new KiwoomCredential("appkey-PRIVATE", "secret-PRIVATE");
            var memberKey = new KiwoomCredential("appkey-PRIVATE-member", "secret-PRIVATE",
                    new KiwoomCredential.MemberScope(1, 1), () -> true);
            var credentials = mock(KiwoomCredentialProvider.class);
            when(credentials.getServiceCredential()).thenReturn(serviceKey);
            when(credentials.getMemberCredential(anyLong())).thenReturn(memberKey);
            var properties = new KiwoomProperties();
            properties.setRealtimePublicSymbols(List.of("005930"));
            var factory = fakeFactory(server, properties);
            var pacer = new RealtimeCommandPacer(scheduler::now, scheduler, 5);
            var registry = SseMemberStreams.registry(scheduler::now);
            var publisher = new SseEventPublisher(registry, KiwoomRealtimeFixtures.MAPPER);
            var shared = new PublicRealtimeConnection(credentials, factory, publisher, properties, pacer, scheduler,
                    () -> 0.0);
            var members = new MemberRealtimeConnections(factory, credentials, registry, publisher, pacer,
                    KiwoomFakeRealtimeServer.STOCK_LIMIT, scheduler, () -> 0.0);
            try {
                shared.start();
                var sse = SseMemberStreams.open(registry, 1, "alice");
                drive(scheduler, () -> shared.state() == PublicRealtimeConnection.State.READY
                        && members.state(1) == MemberRealtimeConnections.State.READY);

                // when
                server.rejectNextLogin("8005");
                server.dropAbruptly(serviceKey.appKey());
                drive(scheduler, () -> server.openedConnections(serviceKey.appKey()) == 3
                        && shared.state() == PublicRealtimeConnection.State.READY);
                server.rejectNextRequest("REG", "105115");
                server.dropAbruptly(serviceKey.appKey());
                drive(scheduler, () -> server.openedConnections(serviceKey.appKey()) == 5
                        && shared.state() == PublicRealtimeConnection.State.READY);
                server.rejectNextRequest("REG", "1");
                server.dropAbruptly(memberKey.appKey());
                drive(scheduler, sse::closedByServer);
            } finally {
                shared.stop();
                members.stop();
                scheduler.runPending();
            }

            // then
            String all = output.getAll();
            assertTrue(all.contains("공용 키움 실시간 연결 끊김"));
            assertTrue(all.contains("공용 키움 실시간 종목 수 한도 거절, 현재 종목 1개"));
            assertTrue(all.contains("회원 1 키움 실시간 재연결 중단, 원인 ACCOUNT_REJECTED"));
            assertPrivate(all, PRIVATE_MESSAGE);
            assertFalse(all.contains(KiwoomFakeRealtimeServer.token(serviceKey.appKey())));
        }
    }

    private static KiwoomRealtimeClientFactory fakeFactory(KiwoomFakeRealtimeServer server,
            KiwoomProperties properties) {
        return new KiwoomRealtimeClientFactory(null, properties) {
            @Override
            public KiwoomWebSocketClient create(KiwoomCredential used, KiwoomWebSocketClient.Events events) {
                var token = new AccessToken(KiwoomFakeRealtimeServer.token(used.appKey()), Instant.now().plusSeconds(600));
                return new KiwoomWebSocketClient(HttpClient.newHttpClient(), server.uri(), () -> token,
                        Duration.ofSeconds(2), events);
            }

            @Override
            public void invalidate(KiwoomCredential used, AccessToken rejected) {
            }
        };
    }

    /** 실제 소켓 콜백과 수동 시계 예약 작업이 함께 진행되도록 시계를 조금씩 움직인다. */
    private static void drive(ManualScheduler scheduler, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            for (int index = 0; index < 5; index++) {
                scheduler.runPending();
                Thread.sleep(4);
            }
            if (condition.getAsBoolean()) {
                return;
            }
            scheduler.advance(Duration.ofMillis(100));
        }
        fail("조건이 충족되지 않았습니다.");
    }

    private static String stackTrace(Throwable error) {
        var result = new StringWriter();
        error.printStackTrace(new PrintWriter(result));
        return result.toString();
    }

    private static void assertPrivate(String diagnostics, String rawMessage) {
        assertFalse(diagnostics.contains(rawMessage));
        SECRETS.forEach(secret -> assertFalse(diagnostics.contains(secret)));
    }
}
