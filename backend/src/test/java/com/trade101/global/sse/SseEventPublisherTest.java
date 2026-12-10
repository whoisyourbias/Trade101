package com.trade101.global.sse;

import com.trade101.domain.account.gateway.HoldingUpdateReceived;
import com.trade101.domain.order.gateway.OrderUpdateReceived;
import com.trade101.domain.stock.gateway.RealtimeStatusChanged;
import com.trade101.domain.stock.gateway.StockTradeReceived;
import com.trade101.global.event.EventAudience;
import com.trade101.global.event.RealtimeEvent;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SseEventPublisherTest {
    static final Instant OBSERVED = Instant.parse("2026-12-07T00:05:00Z");

    @Test
    @DisplayName("서비스와 회원 이벤트를 분리하고 계약 필드만 전송한다")
    void publish_routesByAudienceAndProjectsContract_mixedEvents() {
        // given
        var registry = new SseConnectionRegistry(event -> {});
        var mapper = new JsonMapper();
        var publisher = new SseEventPublisher(registry, mapper);
        var publicFrames = new ArrayList<String>();
        var memberA = new ArrayList<String>();
        var memberB = new ArrayList<String>();
        register(registry, EventAudience.service(), publicFrames);
        register(registry, EventAudience.member(1), memberA);
        var connectionB = register(registry, EventAudience.member(2), memberB);

        // when
        publisher.publish(stock(EventAudience.service()));
        publisher.publish(stock(EventAudience.member(1)));
        publisher.publish(order(EventAudience.member(1)));
        publisher.publish(holding(EventAudience.member(2)));
        registry.remove(connectionB, SseConnectionRegistry.End.COMPLETED);
        publisher.publish(holding(EventAudience.member(2)));
        publisher.publish(holding(EventAudience.member(3)));

        // then
        assertEquals(1, publicFrames.size());
        assertEquals(2, memberA.size());
        assertEquals(1, memberB.size());
        assertEquals(publicFrames.get(0), memberA.get(0));
        assertFrame(mapper, publicFrames.get(0), "stock-trade", """
                {"stockCode":"005930","currentPrice":65000,"changeAmount":0,"changeRatePercent":null,"observedAt":"2026-12-07T00:05:00Z"}
                """);
        assertFrame(mapper, memberA.get(1), "order-update", """
                {"orderNumber":"000001","stockCode":"005930","status":"RECEIVED","cumulativeFilledQuantity":0,"remainingQuantity":1,"observedAt":"2026-12-07T00:05:00Z"}
                """);
        assertFrame(mapper, memberB.get(0), "holding-update", """
                {"stockCode":"005930","holdingQuantity":0,"availableOrderQuantity":null,"observedAt":"2026-12-07T00:05:00Z"}
                """);
    }

    @Test
    @DisplayName("프레임을 만드는 도중 로그아웃한 회원의 이전 연결에는 큐에 넣지 않는다")
    void publishToMember_rejectsRevokedStream_logoutDuringSerialization() {
        // given
        var registry = new SseConnectionRegistry(event -> {});
        var mapper = mock(JsonMapper.class);
        var writer = mock(ObjectWriter.class);
        when(mapper.writer()).thenReturn(writer);
        when(writer.without(SerializationFeature.INDENT_OUTPUT)).thenReturn(writer);
        var audience = EventAudience.member(1);
        var frames = new ArrayList<String>();
        var oldStream = register(registry, audience, frames);
        var owner = registry.currentMemberStream(1).owner();
        var publisher = new SseEventPublisher(registry, mapper);
        when(writer.writeValueAsString(any())).thenAnswer(invocation -> {
            registry.logout(owner, () -> {});
            registry.remove(oldStream, SseConnectionRegistry.End.SHUTDOWN);
            register(registry, audience, frames);
            return "{}";
        });

        // when
        publisher.publishToMember(order(audience), oldStream.id());

        // then
        assertTrue(frames.isEmpty());
        assertNotEquals(oldStream.id(), registry.currentMemberStream(1).id());
    }

    @Test
    @DisplayName("realtime-status는 status 필드만 담아 공용·회원 SSE에 보낸다")
    void publish_encodesStatusOnly_realtimeStatusChanged() {
        // given
        var registry = new SseConnectionRegistry(event -> {});
        var mapper = new JsonMapper();
        var publisher = new SseEventPublisher(registry, mapper);
        var publicFrames = new ArrayList<String>();
        var memberFrames = new ArrayList<String>();
        var otherMember = new ArrayList<String>();
        register(registry, EventAudience.service(), publicFrames);
        register(registry, EventAudience.member(1), memberFrames);
        register(registry, EventAudience.member(2), otherMember);

        // when
        publisher.publish(status(EventAudience.service(), RealtimeStatusChanged.Status.RECOVERING));
        publisher.publish(status(EventAudience.member(1), RealtimeStatusChanged.Status.READY));

        // then
        assertEquals(1, publicFrames.size());
        assertEquals(1, memberFrames.size());
        assertTrue(otherMember.isEmpty());
        assertFrame(mapper, publicFrames.get(0), "realtime-status", """
                {"status":"RECOVERING"}
                """);
        assertFrame(mapper, memberFrames.get(0), "realtime-status", """
                {"status":"READY"}
                """);
    }

    @Test
    @DisplayName("연결 ID를 지정하면 그 공용 SSE 하나에만 보낸다")
    void publishToConnection_sendsToOnePublicStream_connectionIdGiven() {
        // given
        var registry = new SseConnectionRegistry(event -> {});
        var publisher = new SseEventPublisher(registry, new JsonMapper());
        var target = new ArrayList<String>();
        var other = new ArrayList<String>();
        var targetConnection = register(registry, EventAudience.service(), target);
        register(registry, EventAudience.service(), other);

        // when
        publisher.publishToConnection(status(EventAudience.service(), RealtimeStatusChanged.Status.RECOVERING),
                targetConnection.id());

        // then
        assertEquals(1, target.size());
        assertTrue(other.isEmpty());
    }

    @Test
    @DisplayName("닫힌 연결 ID로는 보내지 않는다")
    void publishToConnection_sendsNothing_connectionClosed() {
        // given
        var registry = new SseConnectionRegistry(event -> {});
        var publisher = new SseEventPublisher(registry, new JsonMapper());
        var frames = new ArrayList<String>();
        var connection = register(registry, EventAudience.service(), frames);
        registry.remove(connection, SseConnectionRegistry.End.COMPLETED);

        // when
        publisher.publishToConnection(status(EventAudience.service(), RealtimeStatusChanged.Status.RECOVERING),
                connection.id());

        // then
        assertTrue(frames.isEmpty());
    }

    @Test
    @DisplayName("realtime-status는 공용 대상을 허용하고 계좌 이벤트는 여전히 회원 대상만 허용한다")
    void of_allowsServiceAudience_realtimeStatus() {
        // given
        // when
        var event = status(EventAudience.service(), RealtimeStatusChanged.Status.READY);

        // then
        assertEquals(RealtimeEvent.Type.REALTIME_STATUS, event.type());
        assertThrows(IllegalArgumentException.class, () -> order(EventAudience.service()));
    }

    private SseConnectionRegistry.Connection register(
            SseConnectionRegistry registry, EventAudience audience, List<String> frames) {
        var connection = new SseConnectionRegistry.Connection(
                audience, frame -> frames.add(new String(frame, StandardCharsets.UTF_8)), () -> {});
        registry.register(connection);
        return connection;
    }

    private void assertFrame(JsonMapper mapper, String frame, String name, String expectedJson) {
        assertTrue(frame.startsWith("event: " + name + "\ndata: "));
        assertTrue(frame.endsWith("\n\n"));
        assertEquals(mapper.readTree(expectedJson), mapper.readTree(frame.lines().skip(1).findFirst().orElseThrow()
                .substring("data: ".length())));
    }

    static RealtimeEvent stock(EventAudience audience) {
        return stock(audience, 65000);
    }

    static RealtimeEvent stock(EventAudience audience, long price) {
        return RealtimeEvent.of(audience, OBSERVED, new StockTradeReceived(
                "005930", "005930", StockTradeReceived.Exchange.KRX, null, BigDecimal.valueOf(price), null,
                BigDecimal.ZERO, null, null, null, null));
    }

    static RealtimeEvent order(EventAudience audience) {
        return RealtimeEvent.of(audience, OBSERVED, new OrderUpdateReceived(
                "000001", "000000", "005930", OrderUpdateReceived.Status.RECEIVED, null, null,
                null, null, 1L, 0L, null, null, null, null, null));
    }

    static RealtimeEvent status(EventAudience audience, RealtimeStatusChanged.Status status) {
        return RealtimeEvent.of(audience, OBSERVED, new RealtimeStatusChanged(status));
    }

    static RealtimeEvent holding(EventAudience audience) {
        return RealtimeEvent.of(audience, OBSERVED, new HoldingUpdateReceived(
                "005930", BigDecimal.valueOf(65000), 0L, null, null, null));
    }
}
