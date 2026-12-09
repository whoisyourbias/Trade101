package com.trade101.global.sse;

import com.trade101.domain.stock.gateway.RealtimeSubscriptionGateway;
import java.net.http.HttpClient;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;

import static org.junit.jupiter.api.Assertions.*;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@SpringBootTest(classes = {SseHttpTestSupport.App.class, RealtimeSseTestSupport.RealtimeApp.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.mvc.async.request-timeout=400ms")
class RealtimeSubscriptionTimeoutHttpTest extends RealtimeSseTestSupport {
    @Autowired RealtimeSubscriptionGateway subscriptions;

    @Test
    @DisplayName("HTTP가 만료된 대기 등록·해제를 버리고 기존 구독과 유효한 후속 요청을 유지한다")
    void subscription_skipsUnsentChanges_httpRequestTimesOut() throws Exception {
        // given
        controls.nextAliceTransport.set(HttpClient.newHttpClient());
        try (var alice = member("alice")) {
            assertTrue(alice.frame().startsWith(": connected"));
            firstSubscription("alice", SYMBOL);
            brokers.alice.commands.clear();
            var owner = registry.currentMemberStream(1).owner();
            try (var gate = brokers.alice.commandGate.hold("REG")) {
                var inFlight = subscriptions.change(owner, "000660", true);
                gate.awaitEntered();

                // when
                var expiredPut = change("alice", "035420", true);
                var expiredDelete = change("alice", SYMBOL, false);
                gate.close();
                inFlight.toCompletableFuture().get(4, TimeUnit.SECONDS);
                var valid = change("alice", "035720", true);
                brokers.alice.send(fixture("0B").replace("005930", "035420"));
                brokers.alice.send(fixture("0B"));

                // then
                assertEquals(503, expiredPut.statusCode());
                assertEquals(503, expiredDelete.statusCode());
                assertEquals(200, valid.statusCode());
                assertEquals("000660", brokers.alice.next().at("/data/0/item/0").asText());
                assertEquals("035720", brokers.alice.next().at("/data/0/item/0").asText());
                assertTrue(brokers.alice.commands.isEmpty());
                assertEquals(SYMBOL, alice.event().data().path("stockCode").asText());
            }
        }
    }

    @Test
    @DisplayName("HTTP 만료 전에 키움에 보낸 등록은 승인 후 기존 구독 상태에 반영한다")
    void subscription_retainsApprovedChange_httpTimesOutAfterDispatch() throws Exception {
        // given
        controls.nextAliceTransport.set(HttpClient.newHttpClient());
        try (var alice = member("alice")) {
            assertTrue(alice.frame().startsWith(": connected"));
            firstSubscription("alice", SYMBOL);
            brokers.alice.commands.clear();
            try (var gate = brokers.alice.commandGate.hold("REG")) {
                // when
                var expired = change("alice", "000660", true);
                gate.awaitEntered();
                gate.close();
                var sameSubscription = change("alice", "000660", true);
                brokers.alice.send(fixture("0B").replace("005930", "000660"));

                // then
                assertEquals(503, expired.statusCode());
                assertEquals(200, sameSubscription.statusCode());
                assertEquals("000660", brokers.alice.next().at("/data/0/item/0").asText());
                assertTrue(brokers.alice.commands.isEmpty());
                assertEquals("000660", alice.event().data().path("stockCode").asText());
            }
        }
    }
}
