package com.trade101.infra.kiwoom.websocket;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.client.KiwoomRateLimiter;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import static com.trade101.infra.kiwoom.websocket.KiwoomWebSocketClientTest.await;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(OutputCaptureExtension.class)
class KiwoomWebSocketAuthenticationTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(2);

    @Test
    @DisplayName("핸드셰이크 완료 후 기존 인증 API의 토큰으로 LOGIN JSON을 전송한다")
    void connect_sendsLoginWithIssuedToken_transportHandshakeCompleted(CapturedOutput output) throws Exception {
        // given
        var auth = mock(KiwoomAuthApi.class);
        var credential = new KiwoomCredential("fake-app", "fake-secret");
        when(auth.issue(credential)).thenReturn(WebSocketTestServer.token());
        try (var fixture = new WebSocketTestServer((peer, text) -> {});
                var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), fixture.uri(),
                        auth, credential, TIMEOUT, fixture.events)) {
            // when
            await(client.connect());
            await(client.authentication());

            // then
            assertTrue(client.isAuthenticated());
            assertEquals(1, fixture.events.connections.get());
            assertEquals(1, fixture.events.authentications.get());
            String sent = fixture.loginRequests.poll(3, TimeUnit.SECONDS);
            assertNotNull(sent);
            var mapper = new JsonMapper();
            assertEquals(mapper.readTree("{\"trnm\":\"LOGIN\",\"token\":\"test-access-token\"}"),
                    mapper.readTree(sent));
            verify(auth, times(1)).issue(credential);
            verifyNoMoreInteractions(auth);
            assertFalse(output.toString().contains("test-access-token"));
            client.close();
            assertEquals(1000, fixture.events.closed.poll(3, TimeUnit.SECONDS));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "\"0\""})
    @DisplayName("전송 연결과 인증 완료를 구분하고 LOGIN 성공 후에만 구독을 허용한다")
    void authentication_allowsSubscription_loginSucceeded(String code) throws Exception {
        // given
        try (var fixture = new WebSocketTestServer(TIMEOUT, WebSocketTestServer::token, false,
                (peer, text) -> {
                    if (text.contains("\"REG\"")) {
                        peer.send("{\"trnm\":\"REG\",\"return_code\":0}");
                    }
                })) {
            await(fixture.client.connect());
            assertNotNull(fixture.loginRequests.poll(3, TimeUnit.SECONDS));
            var authentication = fixture.client.authentication().toCompletableFuture();

            // when
            var premature = fixture.client.register("1", "1", List.of("005930"), List.of("0B"));
            boolean readyBeforeLogin = fixture.client.isAuthenticated();
            boolean authCompletedBeforeLogin = authentication.isDone();
            fixture.peer.get().send("{\"trnm\":\"LOGIN\",\"return_code\":" + code + "}");
            await(authentication);
            await(fixture.client.register("1", "1", List.of("005930"), List.of("0B")));

            // then
            assertFalse(readyBeforeLogin);
            assertFalse(authCompletedBeforeLogin);
            assertThrows(ExecutionException.class, () -> await(premature));
            assertTrue(fixture.client.isAuthenticated());
            assertEquals(1, fixture.events.authentications.get());
            assertNotNull(fixture.requests.poll(3, TimeUnit.SECONDS));
            assertTrue(fixture.requests.isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "\"8005\"", "null", "false", "0.0", "4294967296"})
    @DisplayName("정상 코드가 아닌 LOGIN 응답은 인증 실패로 전달하고 재발급하지 않는다")
    void authentication_reportsFailure_loginRejected(String code, CapturedOutput output) throws Exception {
        // given
        var tokenCalls = new AtomicInteger();
        try (var fixture = new WebSocketTestServer(TIMEOUT, () -> {
            tokenCalls.incrementAndGet();
            return WebSocketTestServer.token();
        }, false, (peer, text) -> peer.send(
                "{\"trnm\":\"LOGIN\",\"return_code\":" + code
                        + ",\"return_msg\":\"test-access-token private-account\"}"))) {
            await(fixture.client.connect());

            // when
            var result = fixture.client.authentication();

            // then
            var error = assertThrows(ExecutionException.class, () -> await(result));
            var event = fixture.events.failures.poll(3, TimeUnit.SECONDS);
            assertNotNull(event);
            assertEquals("Authentication rejected", error.getCause().getMessage());
            assertNull(error.getCause().getCause());
            assertFalse(fixture.client.isAuthenticated());
            assertEquals(0, fixture.events.authentications.get());
            assertEquals(1, tokenCalls.get());
            assertTrue(fixture.timer.awaitTermination(3, TimeUnit.SECONDS));
            fixture.peerDisconnected.get(3, TimeUnit.SECONDS);
            assertTrue(fixture.loginRequests.size() <= 1);
            assertFalse((error + " " + event + " " + output).contains("test-access-token"));
            assertFalse((error + " " + event + " " + output).contains("private-account"));
        }
    }

    @Test
    @DisplayName("LOGIN 결과 코드가 누락되면 인증 성공으로 추정하지 않는다")
    void authentication_rejectsResponse_returnCodeMissing() throws Exception {
        // given
        try (var fixture = new WebSocketTestServer(TIMEOUT, WebSocketTestServer::token, false,
                (peer, text) -> peer.send("{\"trnm\":\"LOGIN\"}"))) {
            await(fixture.client.connect());

            // when
            var result = fixture.client.authentication();

            // then
            assertThrows(ExecutionException.class, () -> await(result));
            assertFalse(fixture.client.isAuthenticated());
            assertEquals(0, fixture.events.authentications.get());
        }
    }

    @Test
    @DisplayName("인증 전 JSON 문법 오류는 원문을 노출하지 않고 연결을 정리한다")
    void authentication_reportsSanitizedFailure_malformedLoginResponse(CapturedOutput output) throws Exception {
        // given
        String response = "{\"trnm\":\"LOGIN\",\"private-token\":\"private-account\",";
        try (var fixture = new WebSocketTestServer(TIMEOUT, WebSocketTestServer::token, false,
                (peer, text) -> peer.send(response))) {

            // when
            await(fixture.client.connect());
            var result = fixture.client.authentication();

            // then
            var error = assertThrows(ExecutionException.class, () -> await(result));
            var failure = fixture.events.failures.poll(3, TimeUnit.SECONDS);
            assertSame(error.getCause(), failure);
            assertEquals("Message processing failed", failure.getMessage());
            assertNull(failure.getCause());
            assertFalse(fixture.client.isAuthenticated());
            assertEquals(0, fixture.events.authentications.get());
            fixture.peerDisconnected.get(3, TimeUnit.SECONDS);
            assertTrue(fixture.timer.awaitTermination(3, TimeUnit.SECONDS));
            String diagnostics = error + " " + fixture.events.diagnostics + " " + output;
            assertFalse(diagnostics.contains(response));
            assertFalse(diagnostics.contains("private-token"));
            assertFalse(diagnostics.contains("private-account"));
        }
    }

    @Test
    @DisplayName("LOGIN 대기 중 PING에 응답하더라도 인증 제한 시간은 연장되지 않는다")
    void authentication_timesOut_pingReceivedWhileWaiting() throws Exception {
        // given
        try (var fixture = new WebSocketTestServer(Duration.ofMillis(500), WebSocketTestServer::token,
                false, (peer, text) -> {})) {
            await(fixture.client.connect());
            assertNotNull(fixture.loginRequests.poll(3, TimeUnit.SECONDS));

            // when
            fixture.peer.get().send("{ \"trnm\" : \"PING\", \"extra\" : 1 }");
            var echo = fixture.requests.poll(3, TimeUnit.SECONDS);

            // then
            assertEquals("{ \"trnm\" : \"PING\", \"extra\" : 1 }", echo);
            var error = assertThrows(ExecutionException.class, () -> await(fixture.client.authentication()));
            assertEquals("Authentication timed out", error.getCause().getMessage());
            assertNotNull(fixture.events.failures.poll(3, TimeUnit.SECONDS));
            assertTrue(fixture.timer.awaitTermination(3, TimeUnit.SECONDS));
            fixture.peerDisconnected.get(3, TimeUnit.SECONDS);
            assertFalse(fixture.client.isAuthenticated());
        }
    }

    @Test
    @DisplayName("토큰 조회가 지연되어도 수신 스레드는 PING에 응답할 수 있다")
    void connect_echoesPing_tokenLookupPending() throws Exception {
        // given
        var lookup = new CompletableFuture<AccessToken>();
        try (var fixture = new WebSocketTestServer(TIMEOUT, lookup::join, false, (peer, text) -> {})) {
            await(fixture.client.connect());

            // when
            fixture.peer.get().send("{\"trnm\":\"PING\"}");
            String echo = fixture.requests.poll(3, TimeUnit.SECONDS);
            fixture.client.close();
            lookup.complete(WebSocketTestServer.token());

            // then
            assertEquals("{\"trnm\":\"PING\"}", echo);
            assertThrows(ExecutionException.class, () -> await(fixture.client.authentication()));
            assertFalse(fixture.client.isAuthenticated());
            assertEquals(1000, fixture.events.closed.poll(3, TimeUnit.SECONDS));
            assertTrue(fixture.timer.awaitTermination(3, TimeUnit.SECONDS));
            assertTrue(fixture.loginRequests.isEmpty());
        } finally {
            lookup.complete(WebSocketTestServer.token());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {8001, 8002, 8030, 8050})
    @DisplayName("키 오류·IP 미등록으로 토큰 발급이 실패하면 중단 대상 원인으로 분류한다")
    void authentication_classifiesCredentialRejected_tokenIssueRejected(int code, CapturedOutput output)
            throws Exception {
        // given
        try (var fixture = new WebSocketTestServer(TIMEOUT, () -> {
            KiwoomException.check(true, code);
            return WebSocketTestServer.token();
        }, false, (peer, text) -> {})) {
            await(fixture.client.connect());

            // when
            var result = fixture.client.authentication();

            // then
            var error = assertThrows(ExecutionException.class, () -> await(result));
            var failure = assertInstanceOf(KiwoomWebSocketClient.Failure.class, error.getCause());
            assertEquals(KiwoomWebSocketClient.TokenFailure.CREDENTIAL_REJECTED, failure.tokenFailure());
            assertEquals("Token acquisition failed", failure.getMessage());
            assertNull(failure.getCause());
            assertFalse((failure + " " + output).contains(String.valueOf(code)));
            assertTrue(fixture.loginRequests.isEmpty());
        }
    }

    @Test
    @DisplayName("그 밖의 토큰 발급 실패는 일시 장애로 분류한다")
    void authentication_classifiesTransient_tokenIssueFailsTemporarily() throws Exception {
        // given
        try (var fixture = new WebSocketTestServer(TIMEOUT, () -> {
            throw KiwoomException.upstream();
        }, false, (peer, text) -> {})) {
            await(fixture.client.connect());

            // when
            var result = fixture.client.authentication();

            // then
            var error = assertThrows(ExecutionException.class, () -> await(result));
            var failure = assertInstanceOf(KiwoomWebSocketClient.Failure.class, error.getCause());
            assertEquals(KiwoomWebSocketClient.TokenFailure.TRANSIENT, failure.tokenFailure());
            assertNull(failure.rejectedToken());
        }
    }

    @Test
    @DisplayName("LOGIN 거절은 그 LOGIN에 쓴 토큰을 함께 전달하고 토큰 값은 로그에 남기지 않는다")
    void authentication_exposesRejectedToken_loginRejected(CapturedOutput output) throws Exception {
        // given
        var token = WebSocketTestServer.token();
        try (var fixture = new WebSocketTestServer(TIMEOUT, () -> token, false, (peer, text) ->
                peer.send("{\"trnm\":\"LOGIN\",\"return_code\":8005,\"return_msg\":\"expired\"}"))) {
            await(fixture.client.connect());

            // when
            var result = fixture.client.authentication();

            // then
            var error = assertThrows(ExecutionException.class, () -> await(result));
            var failure = assertInstanceOf(KiwoomWebSocketClient.Failure.class, error.getCause());
            assertEquals(KiwoomWebSocketClient.LoginRejection.TOKEN_INVALID, failure.loginRejection());
            assertEquals(KiwoomWebSocketClient.TokenFailure.NONE, failure.tokenFailure());
            assertSame(token, failure.rejectedToken());
            assertFalse((failure + " " + output).contains(token.value()));
        }
    }

    @Test
    @DisplayName("토큰 공급 오류는 원인을 노출하지 않고 인증 실패로 전달한다")
    void authentication_redactsFailure_tokenSupplierThrows(CapturedOutput output) throws Exception {
        // given
        try (var fixture = new WebSocketTestServer(TIMEOUT, () -> {
            throw new IllegalStateException("test-access-token private-account");
        }, false, (peer, text) -> {})) {
            await(fixture.client.connect());

            // when
            var result = fixture.client.authentication();

            // then
            var error = assertThrows(ExecutionException.class, () -> await(result));
            var event = fixture.events.failures.poll(3, TimeUnit.SECONDS);
            assertNotNull(event);
            assertEquals("Token acquisition failed", event.getMessage());
            assertNull(error.getCause().getCause());
            assertFalse((error + " " + event + " " + output).contains("test-access-token"));
            assertTrue(fixture.loginRequests.isEmpty());
        }
    }

    @Test
    @DisplayName("동시에 들어온 구독 요청은 인증 전 전송되지 않고 종료 후 늦은 LOGIN도 무시한다")
    void authentication_remainsClosed_loginArrivesAfterClose() throws Exception {
        // given
        try (var fixture = new WebSocketTestServer(TIMEOUT, WebSocketTestServer::token, false,
                (peer, text) -> {})) {
            await(fixture.client.connect());
            assertNotNull(fixture.loginRequests.poll(3, TimeUnit.SECONDS));
            var start = new CountDownLatch(1);
            var requests = IntStream.range(0, 8)
                    .mapToObj(i -> CompletableFuture.supplyAsync(() -> {
                        try {
                            start.await();
                            return fixture.client.register("1", "1", List.of("005930"), List.of("0B"));
                        } catch (InterruptedException error) {
                            throw new RuntimeException(error);
                        }
                    })).toList();

            // when
            start.countDown();
            var results = new ArrayList<CompletionStage<Void>>();
            for (var request : requests) {
                results.add(request.get(3, TimeUnit.SECONDS));
            }
            fixture.client.close();
            fixture.peer.get().send("{\"trnm\":\"LOGIN\",\"return_code\":0}");

            // then
            assertThrows(ExecutionException.class, () -> await(fixture.client.authentication()));
            assertFalse(fixture.client.isAuthenticated());
            assertEquals(0, fixture.events.authentications.get());
            for (var result : results) {
                assertThrows(ExecutionException.class, () -> await(result));
            }
            assertTrue(fixture.requests.isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"LOCAL", "REMOTE"})
    @DisplayName("인증된 연결이 사용자 또는 원격 종료로 끝나면 인증 상태를 초기화한다")
    void isAuthenticated_returnsFalse_connectionClosed(String mode) throws Exception {
        // given
        try (var fixture = new WebSocketTestServer((peer, text) -> {})) {
            fixture.connect();
            assertTrue(fixture.client.isAuthenticated());

            // when
            switch (mode) {
                case "LOCAL" -> fixture.client.close();
                case "REMOTE" -> fixture.peer.get().close(1000, "");
                default -> throw new IllegalArgumentException(mode);
            }
            assertNotNull(fixture.events.closed.poll(3, TimeUnit.SECONDS));

            // then
            assertFalse(fixture.client.isAuthenticated());
            assertTrue(fixture.timer.awaitTermination(3, TimeUnit.SECONDS));
            assertThrows(ExecutionException.class, () ->
                    await(fixture.client.register("1", "1", List.of("005930"), List.of("0B"))));
        }
    }
    @Test
    @DisplayName("인증된 연결에서 TCP가 단절되면 인증 상태를 초기화한다")
    void isAuthenticated_returnsFalse_tcpDisconnected() throws Exception {
        // given
        var events = new WebSocketTestServer.RecordedEvents();
        var timer = new ScheduledThreadPoolExecutor(1);
        try (var server = new RawWebSocketTestServer();
                var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), server.uri(),
                        WebSocketTestServer::token, TIMEOUT, events, timer)) {
            await(client.connect());
            await(client.authentication());
            assertTrue(client.isAuthenticated());

            // when
            server.closeTcp();

            // then
            assertNotNull(events.failures.poll(3, TimeUnit.SECONDS));
            assertFalse(client.isAuthenticated());
            assertTrue(timer.awaitTermination(3, TimeUnit.SECONDS));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"service", "member"})
    @DisplayName("서비스·회원 자격증명 모두 기존 REST 발급 API에서 받은 토큰으로 인증한다")
    void connect_reusesRestTokenIssue_credentialProvided(String owner) throws Exception {
        // given
        var credential = new KiwoomCredential("fake-" + owner + "-app", "fake-" + owner + "-secret");
        try (var rest = new MockWebServer();
                var fixture = new WebSocketTestServer((peer, text) -> {})) {
            rest.enqueue(new MockResponse().setHeader("Content-Type", "application/json")
                    .setBody("""
                            {"return_code":0,"token_type":"bearer","token":"issued-test-token",
                             "expires_dt":"20991231235959"}
                            """));
            var auth = new KiwoomAuthApi(RestClient.builder()
                    .baseUrl(rest.url("/").toString()).build(),
                    new KiwoomRateLimiter(), new JsonMapper());
            try (var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), fixture.uri(),
                    auth, credential, TIMEOUT, fixture.events)) {
                // when
                await(client.connect());
                await(client.authentication());

                // then
                assertTrue(client.isAuthenticated());
                var tokenRequest = rest.takeRequest(3, TimeUnit.SECONDS);
                assertNotNull(tokenRequest);
                assertEquals("/oauth2/token", tokenRequest.getPath());
                var mapper = new JsonMapper();
                var body = mapper.readTree(tokenRequest.getBody().readUtf8());
                assertEquals("client_credentials", body.path("grant_type").asText());
                assertEquals(credential.appKey(), body.path("appkey").asText());
                assertEquals(credential.secretKey(), body.path("secretkey").asText());
                assertEquals("issued-test-token", mapper.readTree(
                        fixture.loginRequests.poll(3, TimeUnit.SECONDS)).path("token").asText());
                assertEquals(1, rest.getRequestCount());
                client.close();
                assertNotNull(fixture.events.closed.poll(3, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    @DisplayName("인증 전 REAL 메시지는 시세 계층에 전달하지 않고 연결 실패로 처리한다")
    void authentication_rejectsMessage_realReceivedBeforeLogin() throws Exception {
        // given
        try (var fixture = new WebSocketTestServer(TIMEOUT, WebSocketTestServer::token, false,
                (peer, text) -> peer.send("{\"trnm\":\"REAL\",\"data\":[]}"))) {
            await(fixture.client.connect());

            // when
            var result = fixture.client.authentication();

            // then
            assertThrows(ExecutionException.class, () -> await(result));
            assertTrue(fixture.events.real.isEmpty());
            assertFalse(fixture.client.isAuthenticated());
            assertNotNull(fixture.events.failures.poll(3, TimeUnit.SECONDS));
        }
    }

    @Test
    @DisplayName("인증 완료 콜백에서 즉시 종료해도 인증 이벤트 순서와 최종 종료 상태를 유지한다")
    void authentication_preservesClosedState_completionCallbackClosesConnection() throws Exception {
        // given
        try (var fixture = new WebSocketTestServer(TIMEOUT, WebSocketTestServer::token, false,
                (peer, text) -> {})) {
            await(fixture.client.connect());
            assertNotNull(fixture.loginRequests.poll(3, TimeUnit.SECONDS));
            var closedOnAuthentication = fixture.client.authentication().thenRun(fixture.client::close);

            // when
            fixture.peer.get().send("{\"trnm\":\"LOGIN\",\"return_code\":0}");
            await(closedOnAuthentication);

            // then
            assertEquals(1, fixture.events.authentications.get());
            assertFalse(fixture.client.isAuthenticated());
            assertNotNull(fixture.events.closed.poll(3, TimeUnit.SECONDS));
            assertTrue(fixture.timer.awaitTermination(3, TimeUnit.SECONDS));
        }
    }

}
