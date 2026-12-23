package com.trade101.global.sse;

import com.trade101.domain.stock.gateway.StockChartCollectionEvents;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.event.EventListener;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = {SseHttpTestSupport.App.class, RealtimeSseTestSupport.RealtimeApp.class,
        PublicRealtimeHttpTest.SubscriptionApproval.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PublicRealtimeHttpTest extends RealtimeSseTestSupport {
    @Autowired SubscriptionApproval subscriptionApproval;

    @TestConfiguration(proxyBeanMethods = false)
    static class SubscriptionApproval {
        private final CountDownLatch approved = new CountDownLatch(1);

        @EventListener
        void registered(StockChartCollectionEvents.Subscription event) {
            if (event.accepted().contains(SYMBOL)) {
                approved.countDown();
            }
        }
    }

    @Test
    @DisplayName("공용 키움 연결 한 개의 설정 종목만 두 공개 SSE에 전달한다")
    void publicSse_deliversConfiguredStock_twoAnonymousStreams() throws Exception {
        // given
        try (var first = connect(request("/api/sse/public")); var second = connect(request("/api/sse/public"))) {
            assertTrue(first.frame().startsWith(": connected"));
            assertTrue(second.frame().startsWith(": connected"));
            assertEquals("service-test-token", brokers.service.next().path("token").asText());
            assertEquals("0B", brokers.service.next().at("/data/0/type/0").asText());
            assertTrue(subscriptionApproval.approved.await(5, TimeUnit.SECONDS), "공용 종목 구독 승인이 완료되지 않았습니다.");

            // when
            brokers.service.send(fixture("00"));
            String unknownExchange = fixture("0B").replace("\"KRX\"", "\"unmapped\"");
            brokers.service.send(unknownExchange.replace("005930", "000660"));
            brokers.service.send(unknownExchange);

            var original = first.event().data();
            try (var reopened = connect(request("/api/sse/public"))) {
                // then
                assertTrue(reopened.frame().startsWith(": connected"));
                assertEquals(original, reopened.event().data());
            }
            assertEquals("005930", original.path("stockCode").asText());
            assertEquals("005930", second.event().data().path("stockCode").asText());
            first.close();
            brokers.service.send(unknownExchange);
            assertEquals("005930", second.event().data().path("stockCode").asText());
            assertEquals(1, brokers.service.opened.get());
        }
    }
}
