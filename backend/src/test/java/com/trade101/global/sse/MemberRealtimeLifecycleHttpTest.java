package com.trade101.global.sse;

import com.trade101.global.event.EventAudience;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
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
        brokers.alice.send(fixture("0B"));
        var before = first.event();
        var firstRegistration = registry.currentMemberStream(1);
        first.close();
        awaitDetached(firstRegistration);

        // when
        clock.addAndGet(Duration.ofSeconds(29).toNanos());
        var recovered = member("alice");
        assertTrue(recovered.frame().startsWith(": connected"));
        firstSubscription("alice", SYMBOL);
        assertStored(EventAudience.member(1), before);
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
            assertTrue(quotes.find(EventAudience.member(1), SYMBOL).isEmpty());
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
            try (var replacement = member("bob-second")) {
                assertTrue(replacement.frame().startsWith(": connected"));
                assertEquals(1, brokers.bob.opened.get());
                heldLogin.countDown();
                firstSubscription("bob-second", SYMBOL);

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

    @Test
    @DisplayName("로그아웃 전에 시작한 인증 요청이 늦게 반환돼도 회원 SSE나 키움 연결을 열지 않는다")
    void memberSse_rejectsOldLogin_registrationDelayedUntilAfterLogout() throws Exception {
        // given
        var executor = Executors.newSingleThreadExecutor();
        int oldConnections = brokers.alice.opened.get();
        try (var gate = controls.identityGate.hold("alice-delayed")) {
            var result = executor.submit(() -> {
                try (var stream = member("alice-delayed")) {
                    return stream.response.statusCode();
                }
            });
            gate.awaitEntered();

            // when
            events.publishEvent(new RealtimeMemberLogout(new SseMemberIdentity.Owner(1, "alice-delayed")));
            gate.close();

            // then
            assertEquals(401, result.get(5, TimeUnit.SECONDS));
            assertEquals(oldConnections, brokers.alice.opened.get());
            assertNull(registry.currentMemberStream(1));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("조정기가 밀려도 중간 복구와 재단절을 반영해 같은 키움 연결을 유지한다")
    void memberSse_preservesIntermediateReconnect_lifecycleWorkDelayed() throws Exception {
        // given
        var original = member("alice");
        assertEquals(200, original.response.statusCode());
        assertTrue(original.frame().startsWith(": connected"));
        firstSubscription("alice", SYMBOL);
        var first = registry.currentMemberStream(1);
        assertNotNull(first);
        try (var gate = controls.credentialGate.hold("2"); var other = member("bob")) {
            gate.awaitEntered();

            // when
            original.close();
            awaitDetached(first);
            clock.addAndGet(Duration.ofSeconds(29).toNanos());
            // 중간 접속의 등록·제거 순서를 HTTP 전송 시점과 독립적으로 고정한다.
            var intermediate = new SseConnectionRegistry.Connection(EventAudience.member(1), first.owner(),
                    frame -> {}, () -> {});
            registry.register(intermediate);
            intermediate.firstFrameSent();
            var second = registry.currentMemberStream(1);
            assertNotNull(second);
            assertEquals(intermediate.id(), second.id());
            registry.remove(intermediate, SseConnectionRegistry.End.COMPLETED);
            assertEquals(Duration.ofSeconds(29).toNanos(), second.closedAt());
            clock.addAndGet(Duration.ofSeconds(2).toNanos());
            try (var finalStream = member("alice")) {
                gate.close();
                firstSubscription("alice", SYMBOL);

                // then
                assertTrue(finalStream.frame().startsWith(": connected"));
                assertEquals(1, brokers.alice.opened.get());
                assertEquals(1, brokers.alice.commands.stream()
                        .filter(command -> "REG".equals(command.path("trnm").asText()))
                        .filter(command -> "0B".equals(command.at("/data/0/type/0").asText())).count());
            }
        }
    }

    @Test
    @DisplayName("재접속 없이 30초가 지나면 이전 회원 연결과 구독을 정리한다")
    void memberSse_closesConnection_deadlineExpiresWithoutReconnect() throws Exception {
        // given
        var original = member("alice");
        firstSubscription("alice", SYMBOL);
        var first = registry.currentMemberStream(1);
        try (var gate = controls.credentialGate.hold("2"); var other = member("bob")) {
            gate.awaitEntered();

            // when
            original.close();
            awaitDetached(first);
            clock.addAndGet(Duration.ofSeconds(30).toNanos());
            gate.close();

            // then
            awaitInactive(brokers.alice);
            assertEquals(409, change("alice", SYMBOL, true).statusCode());
            firstSubscription("bob", SYMBOL);
            assertEquals(1, brokers.bob.active.get());
        }
    }

    @Test
    @DisplayName("유예 중 로그아웃하면 이전 회원 자원을 즉시 정리하고 다른 채널은 유지한다")
    void memberSse_cleansDetachedLogin_logoutDuringGrace() throws Exception {
        // given
        var original = member("alice");
        firstSubscription("alice", SYMBOL);
        var previous = registry.currentMemberStream(1);
        try (var other = member("bob"); var publicly = connect(request("/api/sse/public"))) {
            firstSubscription("bob", SYMBOL);
            brokers.alice.send(fixture("0B"));
            assertStored(EventAudience.member(1), original.event());
            brokers.bob.send(fixture("0B"));
            var otherQuote = other.event();
            original.close();
            awaitDetached(previous);
            assertEquals(1, brokers.alice.active.get());

            // when
            events.publishEvent(new RealtimeMemberLogout(previous.owner()));
            awaitInactive(brokers.alice);
            assertTrue(quotes.find(EventAudience.member(1), SYMBOL).isEmpty());
            assertStored(EventAudience.member(2), otherQuote);
            brokers.bob.send(fixture("0B"));
            brokers.service.send(fixture("0B"));

            // then
            assertEquals(409, change("alice", SYMBOL, true).statusCode());
            assertEquals(SYMBOL, other.event().data().path("stockCode").asText());
            assertEquals(SYMBOL, publicly.event().data().path("stockCode").asText());
            try (var fresh = member("alice-second")) {
                assertTrue(fresh.frame().startsWith(": connected"));
                firstSubscription("alice-second", SYMBOL);
                assertEquals(2, brokers.alice.opened.get());
            }
        }
    }

    @Test
    @DisplayName("원격 Close 응답이 지연되는 동안 복구한 SSE는 이전 소켓 종료 뒤 새 키움 연결을 사용한다")
    void memberSse_keepsReplacementOpen_reconnectWhileRemoteCloseReplyPending() throws Exception {
        // given
        var oldTransport = new DeferredCloseTransport();
        controls.nextAliceTransport.set(oldTransport.http);
        var original = member("alice");
        firstSubscription("alice", SYMBOL);
        var previous = registry.currentMemberStream(1);
        original.close();
        awaitDetached(previous);

        // when
        var close = oldTransport.listener.get().onClose(oldTransport.socket, 1000, "");
        assertFalse(close.toCompletableFuture().isDone());
        try {
            clock.addAndGet(Duration.ofSeconds(29).toNanos());
            try (var recovered = member("alice")) {
                assertTrue(recovered.frame().startsWith(": connected"));
                var recoveredRegistration = registry.currentMemberStream(1);
                assertEquals(409, change("alice", SYMBOL, true).statusCode());
                assertEquals(0, brokers.alice.opened.get());
                verify(oldTransport.socket, never()).abort();

                oldTransport.reply.complete(oldTransport.socket);
                close.toCompletableFuture().get(5, TimeUnit.SECONDS);

                // then
                firstSubscription("alice", SYMBOL);
                assertSame(recoveredRegistration, registry.currentMemberStream(1));
                assertEquals(1, brokers.alice.opened.get());
                verify(oldTransport.socket).abort();
                brokers.alice.send(fixture("0B"));
                assertEquals(SYMBOL, recovered.event().data().path("stockCode").asText());
            }
        } finally {
            oldTransport.reply.complete(oldTransport.socket);
        }
    }

    private static final class DeferredCloseTransport {
        private final HttpClient http = mock(HttpClient.class);
        private final WebSocket socket = mock(WebSocket.class);
        private final AtomicReference<WebSocket.Listener> listener = new AtomicReference<>();
        private final CompletableFuture<WebSocket> reply = new CompletableFuture<>();

        private DeferredCloseTransport() {
            var builder = mock(WebSocket.Builder.class);
            when(http.newWebSocketBuilder()).thenReturn(builder);
            when(builder.connectTimeout(any())).thenReturn(builder);
            when(builder.buildAsync(any(), any())).thenAnswer(call -> {
                WebSocket.Listener receiver = call.getArgument(1);
                listener.set(receiver);
                receiver.onOpen(socket);
                return CompletableFuture.completedFuture(socket);
            });
            when(socket.sendClose(anyInt(), anyString())).thenReturn(reply);
            when(socket.sendText(anyString(), eq(true))).thenAnswer(call -> {
                String message = call.getArgument(0);
                String type = message.contains("\"LOGIN\"") ? "LOGIN" : "REG";
                listener.get().onText(socket, "{\"trnm\":\"" + type + "\",\"return_code\":0}", true);
                return CompletableFuture.completedFuture(socket);
            });
        }
    }

    private void awaitInactive(Peer peer) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (peer.active.get() != 0 && System.nanoTime() - deadline < 0) {
            Thread.sleep(10);
        }
        assertEquals(0, peer.active.get());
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
