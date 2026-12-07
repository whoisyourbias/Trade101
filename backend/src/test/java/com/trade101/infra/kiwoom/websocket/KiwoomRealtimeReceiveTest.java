package com.trade101.infra.kiwoom.websocket;

import com.trade101.global.event.EventAudience;
import com.trade101.global.event.RealtimeEvent;
import com.trade101.infra.kiwoom.adapter.KiwoomRealtimeAdapter;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;

import static com.trade101.infra.kiwoom.support.KiwoomRealtimeFixtures.*;
import static com.trade101.infra.kiwoom.websocket.KiwoomWebSocketClientTest.await;
import static com.trade101.infra.kiwoom.websocket.KiwoomWebSocketClientTest.request;
import static org.junit.jupiter.api.Assertions.*;

class KiwoomRealtimeReceiveTest {
    @ParameterizedTest
    @CsvSource({"0B,10,STOCK_TRADE", "00,900,ORDER_UPDATE", "04,930,HOLDING_UPDATE"})
    @DisplayName("잘못된 JSON 앞뒤의 정상 REAL은 같은 연결에서 순서대로 한 번씩 변환한다")
    void real_convertsOrderedEvents_malformedMessageBetweenValidMessages(
            String type, String field, RealtimeEvent.Type eventType) throws Exception {
        // given
        var before = message(type);
        var after = message(type);
        values(before).put(field, "101");
        values(after).put(field, "102");
        EventAudience audience = type.equals("0B") ? EventAudience.service() : EventAudience.member(7);
        var adapter = new KiwoomRealtimeAdapter(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        var expectedBefore = adapter.convert(before, audience);
        var expectedAfter = adapter.convert(after, audience);
        assertEquals(eventType, expectedBefore.events().get(0).type());
        assertEquals(eventType, expectedAfter.events().get(0).type());
        assertNotEquals(expectedBefore, expectedAfter);

        var results = new LinkedBlockingQueue<KiwoomRealtimeAdapter.Result>();
        var recorded = new WebSocketTestServer.RecordedEvents();
        var events = new KiwoomWebSocketClient.Events() {
            @Override
            public void real(JsonNode message) {
                results.add(adapter.convert(message, audience));
            }

            @Override
            public void failed(KiwoomWebSocketClient.Failure failure) {
                recorded.failed(failure);
            }

            @Override
            public void closed(int status) {
                recorded.closed(status);
            }
        };
        var timer = new ScheduledThreadPoolExecutor(1);
        try (var server = new RawWebSocketTestServer();
                var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), server.uri(), WebSocketTestServer::token,
                        Duration.ofSeconds(2), events, timer)) {
            await(client.connect());
            await(client.authentication());
            var registration = request(client, "REG");
            assertNotNull(server.requests.poll(3, TimeUnit.SECONDS));

            // when
            server.sendText(MAPPER.writeValueAsString(before));
            server.sendText("{\"trnm\":\"REAL\",");
            server.sendText(MAPPER.writeValueAsString(after));
            server.sendText("{\"trnm\":\"REG\",\"return_code\":0}");
            await(registration);

            // then
            assertEquals(expectedBefore, results.poll());
            assertEquals(expectedAfter, results.poll());
            assertTrue(results.isEmpty());
            assertTrue(recorded.failures.isEmpty());
            assertTrue(recorded.closed.isEmpty());
            assertTrue(client.isAuthenticated());
        }
    }

    @Test
    @DisplayName("REAL 항목의 변환 실패 후에도 같은 메시지와 다음 메시지를 연결 종료 없이 처리한다")
    void real_convertsFollowingItemsAndMessages_invalidItemReceived() throws Exception {
        // given
        var results = new LinkedBlockingQueue<KiwoomRealtimeAdapter.Result>();
        var failures = new LinkedBlockingQueue<KiwoomWebSocketClient.Failure>();
        Instant receivedAt = Instant.parse("2026-12-05T00:40:22.123Z");
        var adapter = new KiwoomRealtimeAdapter(Clock.fixed(receivedAt, ZoneOffset.UTC));
        var events = new KiwoomWebSocketClient.Events() {
            @Override
            public void real(JsonNode message) {
                results.add(adapter.convert(message, EventAudience.member(7)));
            }

            @Override
            public void failed(KiwoomWebSocketClient.Failure failure) {
                failures.add(failure);
            }
        };
        var timer = new ScheduledThreadPoolExecutor(1);
        try (var server = new RawWebSocketTestServer();
                var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), server.uri(), WebSocketTestServer::token,
                        Duration.ofSeconds(2), events, timer)) {
            await(client.connect());
            await(client.authentication());
            var mixed = message("00");
            values(mixed).put("900", "broken");
            var data = (tools.jackson.databind.node.ArrayNode) mixed.get("data");
            data.add(item(message("0B")));

            // when
            server.sendText(MAPPER.writeValueAsString(mixed));
            server.sendText(MAPPER.writeValueAsString(message("04")));
            var first = results.poll(3, TimeUnit.SECONDS);
            var next = results.poll(3, TimeUnit.SECONDS);
            var registration = client.register("1", "1", java.util.List.of("005930"), java.util.List.of("0B"));
            assertNotNull(server.requests.poll(3, TimeUnit.SECONDS));
            server.sendText("{\"trnm\":\"REG\",\"return_code\":0}");
            await(registration);

            // then
            assertNotNull(first);
            assertNotNull(next);
            assertEquals(1, first.problems().size());
            assertEquals(RealtimeEvent.Type.STOCK_TRADE, first.events().get(0).type());
            assertEquals(RealtimeEvent.Type.HOLDING_UPDATE, next.events().get(0).type());
            assertEquals(receivedAt, next.events().get(0).receivedAt());
            assertTrue(failures.isEmpty());
        } finally {
            timer.shutdownNow();
        }
    }
}
