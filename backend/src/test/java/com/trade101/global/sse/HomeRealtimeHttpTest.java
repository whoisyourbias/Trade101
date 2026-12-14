package com.trade101.global.sse;

import com.trade101.domain.stock.service.MarketSessionService;
import com.trade101.infra.kiwoom.config.MarketCalendarProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles("verification")
@SpringBootTest(classes = {SseHttpTestSupport.App.class, RealtimeSseTestSupport.RealtimeApp.class,
        MarketCalendarProperties.class, MarketSessionService.class},
        properties = "trade101.sse.max-pending-frames=1", webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class HomeRealtimeHttpTest extends RealtimeSseTestSupport {
    @Test
    @DisplayName("한 프레임 대기열에서 재접속하면 보관 시세와 세 상태를 순서대로 받는다")
    void stream_sendsQuoteThenStates_smallQueue() throws Exception {
        // given
        brokers.service.next();
        assertEquals("0B", brokers.service.next().at("/data/0/type/0").asText());
        assertEquals("0s", brokers.service.next().at("/data/0/type/0").asText());
        try (var first = connect(request("/api/sse/public"))) {
            assertTrue(first.frame().startsWith(": connected"));
            assertEquals("market-status", first.event().name());
            assertEquals("READY", first.event().data().path("status").asText());
            assertEquals("subscription-delay", first.event().name());
            brokers.service.send(fixture("0B"));
            var trade = first.event();

            // when
            try (var next = connect(request("/api/sse/public"))) {
                // then
                assertTrue(next.frame().startsWith(": connected"));
                assertEquals(trade.data(), next.event().data());
                assertEquals("market-status", next.event().name());
                assertEquals("READY", next.event().data().path("status").asText());
                assertEquals("subscription-delay", next.event().name());
                brokers.service.send("{\"trnm\":\"REAL\",\"data\":[{\"type\":\"0s\",\"item\":\"\",\"values\":{\"215\":\"4\"}}]}");
                assertEquals("CLOSED", next.event().data().path("status").asText());
            }
        }
    }

    @Test
    @DisplayName("초기 전송 중 변동을 병합하고 완료 후에는 일반 전달로 전환한다")
    void poll_keepsOnlyLatestPerSymbol_initializing() {
        // given
        var pending = new PublicSnapshot();
        byte[] first = {1};
        byte[] last = {2};
        pending.add(first);
        pending.finish();

        // when
        pending.merge("005930", first);
        pending.merge("005930", last);

        // then
        assertSame(first, pending.poll());
        assertSame(last, pending.poll());
        assertNull(pending.poll());
        assertFalse(pending.merge("005930", first));
    }
}
