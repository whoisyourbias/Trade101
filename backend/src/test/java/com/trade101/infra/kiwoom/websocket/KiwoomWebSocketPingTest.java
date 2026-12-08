package com.trade101.infra.kiwoom.websocket;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static com.trade101.infra.kiwoom.websocket.KiwoomWebSocketClientTest.await;
import static org.junit.jupiter.api.Assertions.*;

class KiwoomWebSocketPingTest {
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"trnm\":\"PING\"}",
            "  { \"trnm\" : \"PING\", \"timestamp\" : 123, \"data\" : {\"한글\":\"값\"} }\n",
            "{\"trnm\":\"ping\",\"extra\":[1,2]}",
            "PING", "  ping\r\n", "\"PING\""
    })
    @DisplayName("JSON·일반 문자열 PING은 원본 텍스트 그대로 반환하고 시세 이벤트로 전달하지 않는다")
    void receive_echoesOriginalText_pingReceived(String ping) throws Exception {
        // given
        try (var fixture = new WebSocketTestServer((peer, text) -> {})) {
            fixture.connect();

            // when
            fixture.peer.get().send(ping);
            String echo = fixture.requests.poll(3, TimeUnit.SECONDS);

            // then
            assertEquals(ping, echo);
            assertTrue(fixture.events.real.isEmpty());
            assertTrue(fixture.events.failures.isEmpty());
            assertTrue(fixture.client.isAuthenticated());
        }
    }

    @Test
    @DisplayName("LOGIN 응답 대기 중에도 PING 원문을 반환하고 이후 정상 인증한다")
    void authentication_completesAfterPingEcho_loginResponsePending() throws Exception {
        // given
        try (var fixture = new WebSocketTestServer(Duration.ofSeconds(2), WebSocketTestServer::token,
                false, (peer, text) -> {})) {
            await(fixture.client.connect());
            assertNotNull(fixture.loginRequests.poll(3, TimeUnit.SECONDS));
            String ping = " { \"trnm\": \"PING\", \"sequence\": 7 } ";

            // when
            fixture.peer.get().send(ping);
            String echo = fixture.requests.poll(3, TimeUnit.SECONDS);
            boolean readyBeforeLogin = fixture.client.isAuthenticated();
            fixture.peer.get().send("{\"trnm\":\"LOGIN\",\"return_code\":0}");
            await(fixture.client.authentication());

            // then
            assertEquals(ping, echo);
            assertFalse(readyBeforeLogin);
            assertTrue(fixture.client.isAuthenticated());
            assertTrue(fixture.events.real.isEmpty());
        }
    }

    @Test
    @DisplayName("분할된 JSON PING은 조립한 원문을 그대로 반환한다")
    void receive_echoesCompleteOriginalText_pingFragmented() throws Exception {
        // given
        var events = new WebSocketTestServer.RecordedEvents();
        var timer = new ScheduledThreadPoolExecutor(1);
        try (var server = new RawWebSocketTestServer();
                var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), server.uri(),
                        WebSocketTestServer::token, Duration.ofSeconds(2), events, timer)) {
            await(client.connect());
            await(client.authentication());
            String ping = " { \"trnm\" : \"PING\", \"extra\" : \"추가 필드\" } ";

            // when
            server.sendFragment(ping.substring(0, 20), true, false);
            String premature = server.requests.poll(100, TimeUnit.MILLISECONDS);
            server.sendFragment(ping.substring(20), false, true);
            String echo = server.requests.poll(3, TimeUnit.SECONDS);

            // then
            assertNull(premature);
            assertEquals(ping, echo);
            assertTrue(events.real.isEmpty());
        }
    }

    @Test
    @DisplayName("표준 Ping 제어 프레임은 Pong 제어 프레임으로 응답하고 JSON 메시지를 만들지 않는다")
    void receive_repliesWithControlPong_standardPingFrameReceived() throws Exception {
        // given
        var events = new WebSocketTestServer.RecordedEvents();
        var timer = new ScheduledThreadPoolExecutor(1);
        try (var server = new RawWebSocketTestServer();
                var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), server.uri(),
                        WebSocketTestServer::token, Duration.ofSeconds(2), events, timer)) {
            await(client.connect());
            await(client.authentication());
            byte[] payload = "control-ping".getBytes(StandardCharsets.UTF_8);

            // when
            server.sendControlPing(payload);
            byte[] pong = server.pongs.poll(3, TimeUnit.SECONDS);

            // then
            assertArrayEquals(payload, pong);
            assertTrue(server.requests.isEmpty());
            assertTrue(events.real.isEmpty());
        }
    }

    @Test
    @DisplayName("애플리케이션 PING 응답 전송 후 같은 연결의 후속 메시지를 관찰한다")
    void authentication_observesPingEchoBeforeLaterServerMessage_mockServer() throws Exception {
        // given
        try (var server = new WebSocketTestServer((peer, text) -> { })) {
            var observations = new LinkedBlockingQueue<KiwoomWebSocketClient.Observation>();
            try (var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), server.uri(),
                    WebSocketTestServer::token, Duration.ofSeconds(2),
                    new WebSocketTestServer.RecordedEvents(), observations::add)) {
                client.connect().toCompletableFuture().get(3, TimeUnit.SECONDS);
                client.authentication().toCompletableFuture().get(3, TimeUnit.SECONDS);
                observations.clear();
                var peer = server.peer.get(3, TimeUnit.SECONDS);

                // when
                peer.send("{\"trnm\":\"PING\",\"extra\":\"private-test-value\"}");
                var received = observations.poll(3, TimeUnit.SECONDS);
                var sent = observations.poll(3, TimeUnit.SECONDS);
                peer.send("{\"trnm\":\"REAL\",\"data\":[]}");

                // then
                assertEquals(KiwoomWebSocketClient.Observation.PING_RECEIVED, received);
                assertEquals(KiwoomWebSocketClient.Observation.PING_SENT, sent);
                assertEquals(KiwoomWebSocketClient.Observation.SERVER_MESSAGE,
                        observations.poll(3, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    @DisplayName("응답 실패, PING 부재, 다른 세션의 메시지는 연결 유지 증거가 되지 않는다")
    void await_requiresLaterMessageOnSameSession_incompletePingEvidence() throws Exception {
        // given
        var report = new KiwoomMockWebSocketReport("auth", false);
        var failedEcho = new KiwoomMockWebSocketAuthVerificationTest.PingEvidence(report, "S1");
        var missingPing = new KiwoomMockWebSocketAuthVerificationTest.PingEvidence(report, "S2");
        var missingFollowUp = new KiwoomMockWebSocketAuthVerificationTest.PingEvidence(report, "S3");

        // when
        failedEcho.accept(KiwoomWebSocketClient.Observation.PING_RECEIVED);
        failedEcho.accept(KiwoomWebSocketClient.Observation.PING_SEND_FAILED);
        missingFollowUp.accept(KiwoomWebSocketClient.Observation.PING_RECEIVED);
        missingFollowUp.accept(KiwoomWebSocketClient.Observation.PING_SENT);
        missingPing.accept(KiwoomWebSocketClient.Observation.SERVER_MESSAGE);

        // then
        assertFalse(failedEcho.await(Duration.ZERO, Duration.ZERO));
        assertFalse(missingPing.await(Duration.ZERO, Duration.ZERO));
        assertFalse(missingFollowUp.await(Duration.ZERO, Duration.ZERO));

        missingFollowUp.accept(KiwoomWebSocketClient.Observation.SERVER_MESSAGE);
        assertTrue(missingFollowUp.await(Duration.ZERO, Duration.ZERO));
    }
}
