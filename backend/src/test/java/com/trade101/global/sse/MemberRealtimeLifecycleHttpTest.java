package com.trade101.global.sse;

import com.trade101.global.event.EventAudience;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = {SseHttpTestSupport.App.class, RealtimeSseTestSupport.RealtimeApp.class,
        MemberRealtimeLifecycleHttpTest.ClockConfiguration.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "trade101.sse.heartbeat-interval=30ms")
class MemberRealtimeLifecycleHttpTest extends RealtimeSseTestSupport {
    @Autowired AtomicLong clock;
    @Autowired ApplicationEventPublisher events;
    @Autowired SseEventPublisher publisher;

    @Test
    @DisplayName("29초에 복구하면 기존 연결을 재사용하고 정확히 30초에는 새 연결을 연다")
    void memberSse_reusesOnlyBeforeDeadline_disconnectAndReconnect() throws Exception {
        // given
        var first = member("alice");
        assertTrue(first.frame().startsWith(": connected"));
        firstSubscription("alice", SYMBOL);
        var firstRegistration = registry.currentMemberStream(1);
        first.close();
        awaitDetached(firstRegistration);

        // when
        clock.addAndGet(Duration.ofSeconds(29).toNanos());
        var recovered = member("alice");
        assertTrue(recovered.frame().startsWith(": connected"));
        firstSubscription("alice", SYMBOL);
        var recoveredRegistration = registry.currentMemberStream(1);
        publisher.publishToMember(SseEventPublisherTest.stock(EventAudience.member(1), 10101),
                firstRegistration.id());
        publisher.publishToMember(SseEventPublisherTest.stock(EventAudience.member(1), 20202),
                recoveredRegistration.id());

        // then
        assertEquals(20202, recovered.event().data().path("currentPrice").asInt());
        assertEquals(1, brokers.alice.opened.get());
        recovered.close();
        awaitDetached(recoveredRegistration);
        clock.addAndGet(Duration.ofSeconds(30).toNanos());
        try (var replacement = member("alice")) {
            assertTrue(replacement.frame().startsWith(": connected"));
            firstSubscription("alice", SYMBOL);
            assertEquals(2, brokers.alice.opened.get());
            var active = registry.currentMemberStream(1);
            events.publishEvent(new RealtimeMemberLogout(new SseMemberIdentity.Owner(1, "alice-second")));
            assertEquals(active, registry.currentMemberStream(1));
            events.publishEvent(new RealtimeMemberLogout(active.owner()));
            awaitDetached(active);
            assertEquals(409, change("alice", SYMBOL, true).statusCode());
        }
    }

    @Test
    @DisplayName("인증 완료 전에 로그아웃하면 이전 키움 연결을 정리한 뒤에만 새 접속을 연다")
    void memberSse_serializesReplacement_logoutDuringAuthentication() throws Exception {
        // given
        var heldLogin = brokers.bob.holdNextLogin();
        try (var previous = member("bob")) {
            assertTrue(previous.frame().startsWith(": connected"));
            assertEquals("LOGIN", brokers.bob.next().path("trnm").asText());
            var registration = registry.currentMemberStream(2);

            // when
            events.publishEvent(new RealtimeMemberLogout(registration.owner()));
            awaitDetached(registration);
            try (var replacement = member("bob")) {
                assertTrue(replacement.frame().startsWith(": connected"));
                assertEquals(1, brokers.bob.opened.get());
                heldLogin.countDown();
                firstSubscription("bob", SYMBOL);

                // then
                assertEquals(2, brokers.bob.opened.get());
                assertEquals(1, brokers.bob.peakActive.get());
                var current = registry.currentMemberStream(2);
                events.publishEvent(new RealtimeMemberLogout(current.owner()));
                awaitDetached(current);
            }
        } finally {
            heldLogin.countDown();
        }
    }

    private void awaitDetached(SseConnectionRegistry.MemberStream registration) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (registration.closedAt() == null && System.nanoTime() - deadline < 0) {
            Thread.sleep(10);
        }
        assertNotNull(registration.closedAt());
        assertNull(registry.currentMemberStream(registration.owner().memberId()));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfiguration {
        @Bean
        AtomicLong monotonicTime() {
            return new AtomicLong();
        }

        @Bean
        @Primary
        SseConnectionRegistry controlledRegistry(ApplicationEventPublisher events, AtomicLong clock) {
            return new SseConnectionRegistry(events, clock::get);
        }
    }
}
