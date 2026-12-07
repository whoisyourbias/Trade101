package com.trade101.infra.kiwoom.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;

import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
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
}
