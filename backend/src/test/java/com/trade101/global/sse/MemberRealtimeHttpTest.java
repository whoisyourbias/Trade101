package com.trade101.global.sse;

import com.trade101.domain.stock.gateway.RealtimeSubscriptionGateway;
import com.trade101.global.event.EventAudience;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.annotation.DirtiesContext;

import static org.junit.jupiter.api.Assertions.*;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(classes = {SseHttpTestSupport.App.class, RealtimeSseTestSupport.RealtimeApp.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MemberRealtimeHttpTest extends RealtimeSseTestSupport {
    @Autowired RealtimeSubscriptionGateway subscriptions;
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
            String unknownExchange = fixture("0B").replace("\"KRX\"", "\"unmapped\"");
            brokers.alice.send(unknownExchange.replace("005930", "035420"));
            brokers.alice.send(unknownExchange);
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
            assertEquals(SYMBOL, stock.data().path("stockCode").asText());
            assertFalse(stock.data().has("values"));
            assertFalse(output.getAll().contains("member-1-test-token"));
            assertFalse(output.getAll().contains("member-test"));
            assertFalse(output.getAll().contains("\"trnm\":\"REAL\""));
            var second = b.event();
            assertEquals(20101, second.data().path("currentPrice").asInt());
            var publicTrade = publicly.event();
            assertEquals("stock-trade", publicTrade.name());
            assertEquals(30202, publicTrade.data().path("currentPrice").asInt());
            assertFalse(publicTrade.data().has("accountNumber"));
            assertFalse(publicTrade.data().has("memberId"));
            assertFalse(publicTrade.data().toString().contains("service-test"));
            assertStored(EventAudience.member(1), stock);
            assertStored(EventAudience.member(2), second);
            assertStored(EventAudience.service(), publicTrade);
            assertEquals(200, change("alice", SYMBOL, false).statusCode());
            assertTrue(quotes.find(EventAudience.member(1), SYMBOL).isEmpty());
            assertStored(EventAudience.member(2), second);
            assertStored(EventAudience.service(), publicTrade);
            brokers.alice.send(fixture("0B"));
            brokers.alice.send(fixture("0B").replace("005930", "000660"));
            var remaining = a.event();
            assertStored(EventAudience.member(1), remaining);
            assertEquals("000660", remaining.data().path("stockCode").asText());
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
    @DisplayName("잔고 등록이 대기 중이어도 승인된 주문체결은 본인에게 즉시 전달한다")
    void memberSse_deliversApprovedOrder_holdingRegistrationPending() throws Exception {
        // given
        try (var gate = brokers.alice.commandGate.hold("04"); var a = member("alice"); var b = member("bob");
                var publicly = connect(request("/api/sse/public"))) {
            gate.awaitEntered();
            firstSubscription("bob", SYMBOL);

            // when
            brokers.alice.send(fixture("04"));
            brokers.alice.send(fixture("00"));
            var order = a.event();
            var subscription = change("alice", SYMBOL, true);
            brokers.bob.send(fixture("0B"));
            brokers.service.send(fixture("0B"));
            gate.close();
            firstSubscription("alice", SYMBOL);
            brokers.alice.send(fixture("04"));

            // then
            assertEquals("order-update", order.name());
            assertEquals(409, subscription.statusCode());
            assertEquals("stock-trade", b.event().name());
            assertEquals("stock-trade", publicly.event().name());
            assertEquals("holding-update", a.event().name());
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
    @Test
    @DisplayName("회원 키가 없거나 LOGIN이 거절돼도 공용과 다른 회원 연결은 유지한다")
    void memberSse_keepsOtherStreams_missingCredentialOrLoginRejected() throws Exception {
        // given
        try (var other = member("bob"); var publicly = connect(request("/api/sse/public"))) {
            firstSubscription("bob", SYMBOL);
            brokers.alice.rejectNextLogin();

            // when
            try (var missing = member("missing"); var rejected = member("alice")) {
                assertEquals(200, missing.response.statusCode());
                assertEquals(200, rejected.response.statusCode());
                assertTrue(missing.frame().startsWith(": connected"));
                assertTrue(rejected.frame().startsWith(": connected"));
                assertEquals("LOGIN", brokers.alice.next().path("trnm").asText());
                awaitNoMemberStream(1);
                awaitNoMemberStream(4);
                brokers.bob.send(fixture("0B"));
                brokers.service.send(fixture("0B"));

                // then
                assertEquals(409, change("alice", SYMBOL, true).statusCode());
                assertEquals(409, change("missing", SYMBOL, true).statusCode());
                assertTrue(brokers.alice.commands.isEmpty());
                assertEquals(SYMBOL, other.event().data().path("stockCode").asText());
                assertEquals(SYMBOL, publicly.event().data().path("stockCode").asText());
            }
        }
    }

    @Test
    @DisplayName("REMOVE 거절은 승인 구독을 유지하고 응답 시간 초과는 SSE를 유지한 채 해당 회원 연결만 복구한다")
    void memberSse_distinguishesRemoveRejectionAndTimeout_kiwoomDoesNotApprove() throws Exception {
        // given
        try (var target = member("alice"); var other = member("bob")) {
            firstSubscription("alice", SYMBOL);
            firstSubscription("bob", SYMBOL);

            // when
            brokers.alice.rejectNextRequest();
            var refused = change("alice", SYMBOL, false);
            brokers.alice.send(fixture("0B"));
            var retained = target.event();
            brokers.alice.ignoreNextResponse();
            var timedOut = change("alice", SYMBOL, false);
            var recovering = target.event();
            var ready = target.event(Duration.ofSeconds(10));
            brokers.alice.send(fixture("0B"));
            var restored = target.event();
            brokers.bob.send(fixture("0B"));

            // then
            assertEquals(502, refused.statusCode());
            assertEquals(SYMBOL, retained.data().path("stockCode").asText());
            // 응답 없이 연결이 끝난 요청은 502가 아니라 409다(FR-012a).
            assertEquals(409, timedOut.statusCode());
            assertEquals("RECOVERING", recovering.data().path("status").asText());
            assertEquals("READY", ready.data().path("status").asText());
            assertEquals(SYMBOL, restored.data().path("stockCode").asText());
            assertNotNull(registry.currentMemberStream(1));
            assertEquals(SYMBOL, other.event().data().path("stockCode").asText());
        }
    }

    @Test
    @DisplayName("회원 명령 큐가 가득 차면 포화를 응답하고 승인 순서와 기존 구독을 보존한다")
    void subscription_reportsBusy_memberQueueSaturated() throws Exception {
        // given
        try (var stream = member("alice")) {
            firstSubscription("alice", SYMBOL);
            brokers.alice.commands.clear();
            var owner = registry.currentMemberStream(1).owner();
            var awaiting = new ArrayList<CompletionStage<Void>>();
            try (var gate = brokers.alice.commandGate.hold("REG")) {
                awaiting.add(subscriptions.change(owner, "000660", true));
                gate.awaitEntered();

                // when
                awaiting.add(subscriptions.change(owner, "000660", false));
                for (int index = 2; index < 32; index++) {
                    awaiting.add(subscriptions.change(owner, SYMBOL, true));
                }
                var busy = change("alice", "035420", true);
                gate.close();
                for (var result : awaiting) {
                    result.toCompletableFuture().get(5, TimeUnit.SECONDS);
                }
                brokers.alice.send(fixture("0B").replace("005930", "000660"));
                brokers.alice.send(fixture("0B"));

                // then
                assertEquals(429, busy.statusCode());
                assertTrue(busy.body().contains("REALTIME_SUBSCRIPTION_BUSY"));
                assertEquals("REG", brokers.alice.next().path("trnm").asText());
                assertEquals("REMOVE", brokers.alice.next().path("trnm").asText());
                assertTrue(brokers.alice.commands.isEmpty());
                assertEquals(SYMBOL, stream.event().data().path("stockCode").asText());
            }
        }
    }

    private void awaitNoMemberStream(long memberId) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(4).toNanos();
        while (registry.currentMemberStream(memberId) != null && System.nanoTime() - deadline < 0) {
            Thread.sleep(10);
        }
        assertNull(registry.currentMemberStream(memberId));
    }
}
