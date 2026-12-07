package com.trade101.infra.kiwoom.websocket;

import static com.trade101.infra.kiwoom.websocket.KiwoomWebSocketClient.Observation.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class KiwoomMockWebSocketSubscriptionTest {
    @Test
    @DisplayName("구독 전과 해제 후 이벤트를 등록 구간의 대상 수신 수에서 제외한다")
    void observe_countsMatchingEvents_onlyDuringActiveRegistration() throws Exception {
        // given
        var evidence = new KiwoomMockWebSocketSubscriptionVerificationTest.SubscriptionEvidence("0B", "005930");
        var json = new JsonMapper();
        var target = json.readTree("{\"trnm\":\"REAL\",\"data\":[{\"type\":\"0B\",\"item\":\"005930\",\"values\":{\"id\":\"private\"}}]}");
        var other = json.readTree("{\"trnm\":\"REAL\",\"data\":[{\"type\":\"04\"}]}");

        // when
        evidence.real(target);
        evidence.observe(REGISTERED);
        evidence.real(other);
        evidence.real(target);
        evidence.observe(REMOVED);
        evidence.real(target);

        // then
        assertEquals(1, evidence.activeCount());
        assertEquals(1, evidence.removedCount());
    }

    @Test
    @DisplayName("등록 성공만 관찰하면 REAL 미수신으로 판정한다")
    void observe_doesNotCountReal_registrationAckOnly() throws Exception {
        // given
        var evidence = new KiwoomMockWebSocketSubscriptionVerificationTest.SubscriptionEvidence("00", "");

        // when
        evidence.observe(REGISTERED);
        evidence.observe(REMOVED);

        // then
        assertEquals(0, evidence.activeCount());
    }
    @ParameterizedTest
    @CsvSource({"0B,005930", "00,''", "04,''"})
    @DisplayName("유형별 등록·해제 요청에 대응하는 응답을 별도로 확인한다")
    void request_reportsRegistrationAndRemovalResponses_eachType(String type, String item) throws Exception {
        // given
        var evidence = new KiwoomMockWebSocketSubscriptionVerificationTest.SubscriptionEvidence(type, item);
        var report = new KiwoomMockWebSocketReport("subscriptions", false);
        var mapper = new JsonMapper();
        try (var server = new WebSocketTestServer((peer, text) -> {
            String operation = mapper.readTree(text).path("trnm").asText();
            peer.send(mapper.createObjectNode().put("trnm", operation).put("return_code", 0).toString());
        }); var session = new KiwoomMockWebSocketSession(KiwoomMockWebSocketSession.http(), server.uri(),
                WebSocketTestServer.token(), Duration.ofSeconds(2), report, report.connection("A", "ISSUED"),
                evidence::real, evidence::observe)) {
            var ok = KiwoomMockWebSocketReport.Status.OK;
            assertEquals(ok, session.connect());
            assertEquals(ok, session.login());

            // when
            var register = session.observe("REG", session.client().register("1", "1", List.of(item), List.of(type)));
            var remove = session.observe("REMOVE", session.client().remove("1", List.of(item), List.of(type)));
            var registerRequest = mapper.readTree(server.requests.remove());
            var removeRequest = mapper.readTree(server.requests.remove());

            // then
            assertEquals(ok, register);
            assertEquals(ok, remove);
            assertEquals(type, registerRequest.path("data").path(0).path("type").path(0).asText());
            assertEquals(item, registerRequest.path("data").path(0).path("item").path(0).asText());
            assertEquals("REMOVE", removeRequest.path("trnm").asText());
            assertEquals(0, evidence.activeCount());
        }
    }

    @ParameterizedTest
    @CsvSource({"0B,005930,005930", "00,'',000660", "04,'',000660"})
    @DisplayName("가짜 서버의 REAL에서 배열과 유형 및 종목 조건에 맞는 항목만 집계한다")
    void real_filtersWrongShapeAndOtherSymbols_wireMessages(String type, String item, String matched) throws Exception {
        // given
        var evidence = new KiwoomMockWebSocketSubscriptionVerificationTest.SubscriptionEvidence(type, item);
        var report = new KiwoomMockWebSocketReport("subscriptions", false);
        var mapper = new JsonMapper();
        try (var server = new WebSocketTestServer((peer, text) -> {
            String operation = mapper.readTree(text).path("trnm").asText();
            peer.send(mapper.createObjectNode().put("trnm", operation).put("return_code", 0).toString());
        }); var session = new KiwoomMockWebSocketSession(KiwoomMockWebSocketSession.http(), server.uri(),
                WebSocketTestServer.token(), Duration.ofSeconds(2), report, report.connection("A", "ISSUED"),
                evidence::real, evidence::observe)) {
            var ok = KiwoomMockWebSocketReport.Status.OK;
            assertEquals(ok, session.connect());
            assertEquals(ok, session.login());
            assertEquals(ok, session.observe("REG", session.client().register("1", "1", List.of(item), List.of(type))));

            // when
            var peer = server.peer.get(2, TimeUnit.SECONDS);
            peer.send("""
                    {"trnm":"REAL","data":{"entry":{"type":"%s","item":"%s"}}}
                    """.formatted(type, matched));
            peer.send("""
                    {"trnm":"REAL","data":[{"type":"%s","item":"%s"},{"type":"0A","item":"%s"}]}
                    """.formatted(type, matched, matched));
            if ("0B".equals(type)) {
                peer.send("""
                        {"trnm":"REAL","data":[{"type":"0B","item":"000660"},{"type":"0B"}]}
                        """);
            }
            assertEquals(ok, session.observe("REMOVE", session.client().remove("1", List.of(item), List.of(type))));

            // then
            assertEquals(1, evidence.activeCount());
        }
    }
}
