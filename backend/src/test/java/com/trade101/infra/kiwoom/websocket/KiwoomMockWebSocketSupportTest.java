package com.trade101.infra.kiwoom.websocket;

import static com.trade101.infra.kiwoom.websocket.KiwoomMockWebSocketReport.Status.NOT_OBSERVED;
import static com.trade101.infra.kiwoom.websocket.KiwoomMockWebSocketReport.Status.OK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class KiwoomMockWebSocketSupportTest {
    private static final String PREFIX = KiwoomMockWebSocketEnvironment.PREFIX;

    @Test
    @DisplayName("전용 작업과 실행 플래그가 없거나 자격증명 A가 빠지면 초기 설정을 거절한다")
    void read_rejectsBeforeNetworking_missingOptInOrPrimary() {
        // given
        Map<String, String> empty = Map.of();
        Map<String, String> enabled = Map.of(PREFIX + "WS_VERIFY", "1");

        // when
        var failure = assertThrows(IllegalStateException.class, () -> KiwoomMockWebSocketEnvironment.read(empty, true));

        // then
        assertThat(failure.getMessage()).contains("opt-in flag");
        assertThrows(IllegalStateException.class, () -> KiwoomMockWebSocketEnvironment.read(enabled, false));
        assertThrows(IllegalArgumentException.class, () -> KiwoomMockWebSocketEnvironment.read(enabled, true));
    }

    @Test
    @DisplayName("자격증명 B가 빠졌거나 A와 같은 앱일 때 해당 조합 조건만 표시한다")
    void read_reportsSecondaryAvailability_sameOrMissingCredential() {
        // given
        var input = new HashMap<>(Map.of(PREFIX + "WS_VERIFY", "1", PREFIX + "APP_KEY_A", "key-a",
                PREFIX + "SECRET_KEY_A", "secret-a", PREFIX + "SYMBOL", "not-a-symbol"));

        // when
        var missing = KiwoomMockWebSocketEnvironment.read(input, true);
        input.put(PREFIX + "APP_KEY_B", "key-a");
        input.put(PREFIX + "SECRET_KEY_B", "secret-b");
        var invalid = KiwoomMockWebSocketEnvironment.read(input, true);

        // then
        assertEquals("MISSING_CREDENTIAL_B", missing.secondaryStatus());
        assertEquals("INVALID_CREDENTIAL_B", invalid.secondaryStatus());
        assertEquals("", invalid.symbol());
        assertNotNull(invalid.primary());
    }

    @Test
    @DisplayName("모의 REST 리다이렉트를 따르지 않고 상태만 출력한다")
    void issue_reportsStatusWithoutFollowingRedirect_privateResponse() throws Exception {
        // given
        try (var server = new MockWebServer()) {
            server.enqueue(new MockResponse().setResponseCode(302)
                    .setHeader("Location", "/private-token").setBody("private-account private-order"));
            server.enqueue(new MockResponse().setResponseCode(500));
            var tokens = new KiwoomMockWebSocketSession.Tokens(KiwoomMockWebSocketSession.http(),
                    server.url("/").uri());
            var report = new KiwoomMockWebSocketReport("auth", false);
            String label = report.connection("A", "ISSUED");

            // when
            var token = tokens.issue(new KiwoomCredential("private-key", "private-secret"), report, label);
            var buffer = new ByteArrayOutputStream();
            report.print(new PrintStream(buffer, true, StandardCharsets.UTF_8), false);

            // then
            assertNull(token);
            assertEquals(1, server.getRequestCount());
            assertThat(buffer.toString(StandardCharsets.UTF_8)).contains("stage=TOKEN status=FAILED http=302")
                    .doesNotContain("private-key", "private-secret", "private-token", "private-account", "private-order");
        }
    }

    @Test
    @DisplayName("LOGIN 응답 대기 초과를 기록하고 연결 자원을 정리한다")
    void login_reportsTimeoutAndTermination_serverDoesNotAnswer() throws Exception {
        // given
        try (var server = new WebSocketTestServer(Duration.ofSeconds(2), WebSocketTestServer::token, false,
                (peer, text) -> { })) {
            URI endpoint = server.uri();
            var report = new KiwoomMockWebSocketReport("auth", false);
            String label = report.connection("A", "ISSUED");

            // when
            try (var session = new KiwoomMockWebSocketSession(KiwoomMockWebSocketSession.http(), endpoint,
                    WebSocketTestServer.token(), Duration.ofMillis(500), report, label, message -> { },
                    observation -> { })) {
                assertEquals(KiwoomMockWebSocketReport.Status.OK, session.connect());
                var result = session.login();

                // then
                assertEquals(KiwoomMockWebSocketReport.Status.TIMEOUT, result);
                assertTrue(session.awaitTermination(Duration.ofSeconds(1)));
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"remote,REMOTE_CLOSED,true", "transport,TRANSPORT_FAILED,false",
            "local,LOCAL_CLOSED,false", "rejection,REJECTED,true"})
    @DisplayName("LOGIN 중 서버 응답과 로컬 종료 및 전송 오류를 구분한다")
    void login_separatesServerDecisionFromDisconnect_distinctTerminalEvents(
            String scenario, String expected, boolean serverDecision) throws Exception {
        // given
        var report = new KiwoomMockWebSocketReport("auth", false);
        try (var server = new WebSocketTestServer(Duration.ofSeconds(2), WebSocketTestServer::token, false,
                (peer, text) -> {
                    switch (scenario) {
                        case "remote" -> peer.close(1008, "private-close-reason");
                        case "transport" -> peer.cancel();
                        case "rejection" -> peer.send("{\"trnm\":\"LOGIN\",\"return_code\":1}");
                        default -> { }
                    }
                }); var session = new KiwoomMockWebSocketSession(KiwoomMockWebSocketSession.http(), server.uri(),
                        WebSocketTestServer.token(), Duration.ofSeconds(2), report,
                        report.connection("A", "SYNTHETIC_INVALID"), message -> { }, observation -> { })) {
            assertEquals(KiwoomMockWebSocketReport.Status.OK, session.connect());

            // when
            if ("local".equals(scenario)) {
                assertNotNull(server.loginRequests.poll(2, TimeUnit.SECONDS));
                session.close();
            }
            var result = session.login();
            assertTrue(session.awaitTermination(Duration.ofSeconds(2)));

            // then
            assertEquals(expected, result.name());
            assertEquals(serverDecision, result.observedServerDecision());
            assertEquals(serverDecision, KiwoomMockWebSocketAuthVerificationTest.observedNegativeLogin(session, result));
            assertEquals(serverDecision, KiwoomMockWebSocketConcurrencyVerificationTest.observedCombination(
                    OK, result, NOT_OBSERVED, session.terminalStatus()));
            assertEquals(serverDecision, KiwoomMockWebSocketConcurrencyVerificationTest.observedCombination(
                    OK, OK, NOT_OBSERVED, session.terminalStatus()));
        }
    }

    @Test
    @DisplayName("발급된 모의 토큰은 토큰 발급 요청 없이 LOGIN에 사용하고 출력에서는 가린다")
    void primaryToken_bypassesRestAndRedactsValue_suppliedToken() throws Exception {
        // given
        String supplied = "private-supplied-token";
        var environment = KiwoomMockWebSocketEnvironment.read(
                Map.of(PREFIX + "WS_VERIFY", "1", PREFIX + "ACCESS_TOKEN_A", supplied), true);
        var report = new KiwoomMockWebSocketReport("auth", false);
        String label = report.connection("A", environment.primaryTokenPreparation());
        try (var rest = new MockWebServer(); var socket = new WebSocketTestServer((peer, text) -> { })) {
            var http = KiwoomMockWebSocketSession.http();
            var tokens = new KiwoomMockWebSocketSession.Tokens(http, rest.url("/").uri());

            // when
            var token = tokens.primary(environment, report, label);
            try (var session = new KiwoomMockWebSocketSession(http, socket.uri(), token, Duration.ofSeconds(2),
                    report, label, message -> { }, observation -> { })) {
                assertEquals(KiwoomMockWebSocketReport.Status.OK, session.connect());
                var result = session.login();

                // then
                assertEquals(KiwoomMockWebSocketReport.Status.OK, result);
                assertThat(socket.loginRequests.remove()).contains(supplied);
                assertEquals(0, rest.getRequestCount());
            }
        }
        var output = new ByteArrayOutputStream();
        report.print(new PrintStream(output, true, StandardCharsets.UTF_8), true);
        assertThat(output.toString(StandardCharsets.UTF_8)).contains("source=SUPPLIED").doesNotContain(supplied);
        assertThat(environment.toString()).doesNotContain(supplied);
    }

    @Test
    @DisplayName("서버가 WebSocket 업그레이드를 거절하면 전송 장애와 구분한다")
    void connect_preservesServerDecision_handshakeRejected() throws Exception {
        // given
        var report = new KiwoomMockWebSocketReport("concurrency", false);
        try (var server = new MockWebServer()) {
            server.enqueue(new MockResponse().setResponseCode(403));
            var endpoint = URI.create(server.url("/api/websocket").toString().replace("http:", "ws:"));
            try (var session = new KiwoomMockWebSocketSession(KiwoomMockWebSocketSession.http(), endpoint,
                    WebSocketTestServer.token(), Duration.ofSeconds(2), report, report.connection("A", "REUSED"),
                    message -> { }, observation -> { })) {
                // when
                var result = session.connect();
                assertTrue(session.awaitTermination(Duration.ofSeconds(2)));

                // then
                assertEquals(KiwoomMockWebSocketReport.Status.REJECTED, result);
                assertTrue(KiwoomMockWebSocketConcurrencyVerificationTest.observedCombination(
                        result, KiwoomMockWebSocketReport.Status.NOT_RUN, NOT_OBSERVED, session.terminalStatus()));
            }
        }
    }

    @Test
    @DisplayName("토큰 준비 전에 닫힌 원격 세션은 무효 토큰 인증 증거로 인정하지 않는다")
    void login_rejectsNegativeEvidence_serverClosesBeforeTokenIsReady() throws Exception {
        // given
        var preparedToken = new CompletableFuture<AccessToken>();
        var tokenRequested = new CountDownLatch(1);
        var report = new KiwoomMockWebSocketReport("auth", false);
        try (var server = new WebSocketTestServer((peer, text) -> { });
                var session = new KiwoomMockWebSocketSession(KiwoomMockWebSocketSession.http(), server.uri(), () -> {
                    tokenRequested.countDown();
                    return preparedToken.join();
                }, Duration.ofSeconds(4), report, report.connection("A", "SYNTHETIC_INVALID"),
                        message -> { }, observation -> { })) {
            assertEquals(OK, session.connect());
            assertTrue(tokenRequested.await(2, TimeUnit.SECONDS));

            // when
            assertTrue(server.peer.get(2, TimeUnit.SECONDS).close(1000, ""));
            var result = session.login();

            // then
            assertEquals(KiwoomMockWebSocketReport.Status.REMOTE_CLOSED, result);
            assertFalse(KiwoomMockWebSocketAuthVerificationTest.observedNegativeLogin(session, result));
            assertTrue(server.loginRequests.isEmpty());
            var output = new ByteArrayOutputStream();
            report.print(new PrintStream(output, true, StandardCharsets.UTF_8), false);
            assertThat(output.toString(StandardCharsets.UTF_8)).contains("stage=LOGIN status=REMOTE_CLOSED",
                    "requestSent=false");
        } finally {
            preparedToken.complete(WebSocketTestServer.token());
        }
    }
}
