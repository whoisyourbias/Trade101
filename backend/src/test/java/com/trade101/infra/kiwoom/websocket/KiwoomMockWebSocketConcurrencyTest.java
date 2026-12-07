package com.trade101.infra.kiwoom.websocket;

import static org.junit.jupiter.api.Assertions.*;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class KiwoomMockWebSocketConcurrencyTest {
    @Test
    @DisplayName("토큰 객체가 달라도 실제 값이 같으면 동일 토큰으로 판정한다")
    void relation_comparesValues_separateIssuance() {
        // given
        var first = token("test-first");
        var same = token("test-first");
        var distinct = token("test-distinct");

        // when
        var repeated = KiwoomMockWebSocketConcurrencyVerificationTest.relation(first, same);
        var changed = KiwoomMockWebSocketConcurrencyVerificationTest.relation(first, distinct);

        // then
        assertEquals("SAME", repeated);
        assertEquals("DIFFERENT", changed);
        assertEquals("UNKNOWN", KiwoomMockWebSocketConcurrencyVerificationTest.relation(first, null));
    }

    @Test
    @DisplayName("첫 연결이 두 번째 접속 전에 종료된 사례를 중첩으로 표시하지 않는다")
    void overlap_requiresIntersectingConnections_firstSessionCloses() {
        // given
        Long firstOpened = 10L;
        Long firstClosed = 20L;

        // when
        boolean closedFirst = KiwoomMockWebSocketConcurrencyVerificationTest.overlap(firstOpened, firstClosed, 25L);
        boolean concurrent = KiwoomMockWebSocketConcurrencyVerificationTest.overlap(firstOpened, firstClosed, 15L);

        // then
        assertFalse(closedFirst);
        assertTrue(concurrent);
        assertTrue(KiwoomMockWebSocketConcurrencyVerificationTest.overlap(firstOpened, null, 25L));
        assertFalse(KiwoomMockWebSocketConcurrencyVerificationTest.overlap(firstOpened, null, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"SAME_TOKEN", "DISTINCT_TOKEN", "DISTINCT_CREDENTIAL"})
    @DisplayName("두 세션을 따로 인증하고 토큰 관계와 연결 중첩을 확인한다")
    void connect_recordsOverlappingSessions_mockServers(String scenario) throws Exception {
        // given
        var report = new KiwoomMockWebSocketReport("concurrency", false);
        var http = KiwoomMockWebSocketSession.http();
        var firstToken = token("test-first");
        boolean same = "SAME_TOKEN".equals(scenario);
        var secondToken = same ? firstToken : token("test-second");
        var secondCredential = "DISTINCT_CREDENTIAL".equals(scenario) ? "B" : "A";

        try (var firstServer = new WebSocketTestServer((peer, text) -> { });
                var secondServer = new WebSocketTestServer((peer, text) -> { });
                var first = new KiwoomMockWebSocketSession(http, firstServer.uri(), firstToken,
                        Duration.ofSeconds(2), report, report.connection("A", "ISSUED"),
                        message -> { }, observation -> { });
                var second = new KiwoomMockWebSocketSession(http, secondServer.uri(), secondToken,
                        Duration.ofSeconds(2), report, report.connection(secondCredential, same ? "REUSED" : "ISSUED"),
                        message -> { }, observation -> { })) {
            // when
            var firstConnection = first.connect();
            var firstLogin = first.login();
            var secondConnection = second.connect();
            var secondLogin = second.login();

            // then
            var ok = KiwoomMockWebSocketReport.Status.OK;
            assertEquals(ok, firstConnection);
            assertEquals(ok, firstLogin);
            assertEquals(ok, secondConnection);
            assertEquals(ok, secondLogin);
            assertTrue(KiwoomMockWebSocketConcurrencyVerificationTest.overlap(
                    first.openedAt(), first.endedAt(), second.openedAt()));
            assertEquals(same ? "SAME" : "DIFFERENT",
                    KiwoomMockWebSocketConcurrencyVerificationTest.relation(firstToken, secondToken));
        }
    }

    private AccessToken token(String value) {
        return new AccessToken(value, Instant.now().plusSeconds(30));
    }
}
