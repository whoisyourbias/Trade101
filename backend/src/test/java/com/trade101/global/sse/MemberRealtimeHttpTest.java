package com.trade101.global.sse;

import org.junit.jupiter.api.DisplayName;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(classes = {SseHttpTestSupport.App.class, RealtimeSseTestSupport.RealtimeApp.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MemberRealtimeHttpTest extends RealtimeSseTestSupport {
    @Test
    @DisplayName("회원의 키움 시세와 계좌 이벤트가 본인에게만 전달되고 종목 해제 후에도 계좌 구독을 유지한다")
    void memberSse_isolatesEvents_stockUnsubscribed(CapturedOutput output) throws Exception {
        // given
        try (var a = member("alice"); var b = member("bob"); var publicly = connect(request("/api/sse/public"))) {
            assertTrue(a.frame().startsWith(": connected"));
            assertTrue(b.frame().startsWith(": connected"));
            assertTrue(publicly.frame().startsWith(": connected"));
            assertEquals("member-1-test-token", brokers.alice.next().path("token").asText());
            var orderRegistration = brokers.alice.next();
            assertEquals("00", orderRegistration.at("/data/0/type/0").asText());
            assertEquals("", orderRegistration.at("/data/0/item/0").asText());
            assertEquals("04", brokers.alice.next().at("/data/0/type/0").asText());
            firstSubscription("alice", SYMBOL);
            firstSubscription("alice", "000660");
            firstSubscription("bob", SYMBOL);
            assertEquals(409, change("alice-second", SYMBOL, false).statusCode());

            // when
            brokers.alice.send(fixture("00"));
            brokers.alice.send(fixture("04"));
            brokers.alice.send(fixture("0B"));
            var order = a.event();
            var holding = a.event();
            var stock = a.event();
            brokers.bob.send(fixture("0B").replace("-20800", "20101"));
            brokers.service.send(fixture("0B").replace("-20800", "30202"));

            // then
            assertEquals("order-update", order.name());
            assertEquals("holding-update", holding.name());
            assertEquals("stock-trade", stock.name());
            assertFalse(order.data().has("accountNumber"));
            assertFalse(holding.data().has("memberId"));
            assertFalse(stock.data().has("values"));
            assertFalse(output.getAll().contains("member-1-test-token"));
            assertFalse(output.getAll().contains("member-test"));
            assertFalse(output.getAll().contains("\"trnm\":\"REAL\""));
            assertEquals(20101, b.event().data().path("currentPrice").asInt());
            assertEquals(30202, publicly.event().data().path("currentPrice").asInt());
            assertEquals(200, change("alice", SYMBOL, false).statusCode());
            brokers.alice.send(fixture("0B"));
            brokers.alice.send(fixture("0B").replace("005930", "000660"));
            assertEquals("000660", a.event().data().path("stockCode").asText());
            assertEquals(200, change("alice", "000660", false).statusCode());
            assertEquals(200, change("alice", "000660", false).statusCode());
            brokers.alice.send(fixture("0B").replace("005930", "000660"));
            brokers.alice.send(fixture("04"));
            assertEquals("holding-update", a.event().name());
            assertEquals(1, brokers.alice.opened.get());

            brokers.alice.rejectNextRequest();
            assertEquals(502, change("alice", SYMBOL, true).statusCode());
            assertEquals(200, change("alice", SYMBOL, true).statusCode());
            assertEquals(401, change("unknown", SYMBOL, true).statusCode());
        }
    }
    @Test
    @DisplayName("회원 자격증명이 서비스와 같으면 공용 키움 연결을 재사용하지 않는다")
    void memberSse_rejectsServiceCredential_whenProviderReturnsSameAppKey() throws Exception {
        // given
        long serviceDeadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
        while (brokers.service.opened.get() == 0 && System.nanoTime() - serviceDeadline < 0) {
            Thread.sleep(10);
        }
        assertEquals(1, brokers.service.opened.get());

        // when
        try (var rejected = member("collision")) {
            long deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
            while (registry.currentMemberStream(3) != null && System.nanoTime() - deadline < 0) {
                Thread.sleep(10);
            }

            // then
            assertNull(registry.currentMemberStream(3));
            assertEquals(1, brokers.service.opened.get());
            assertEquals(409, change("collision", SYMBOL, true).statusCode());
        }
    }
}
