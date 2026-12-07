package com.trade101.infra.kiwoom.websocket;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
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
