package com.trade101.infra.kiwoom.websocket;

import com.trade101.global.realtime.EventAudience;
import com.trade101.global.realtime.RealtimeEvent;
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
import tools.jackson.databind.JsonNode;

import static com.trade101.infra.kiwoom.support.KiwoomRealtimeFixtures.*;
import static com.trade101.infra.kiwoom.websocket.KiwoomWebSocketClientTest.await;
import static org.junit.jupiter.api.Assertions.*;

class KiwoomRealtimeReceiveTest {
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
