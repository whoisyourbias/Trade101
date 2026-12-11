package com.trade101.global.sse;

import com.trade101.infra.kiwoom.support.KiwoomFakeRealtimeServer;
import com.trade101.infra.kiwoom.support.RealtimeFailureDiagnostics;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.test.annotation.DirtiesContext;

import static org.junit.jupiter.api.Assertions.*;

/** 키움 연결 상태를 SSE로 알리는 계약(contracts/sse-realtime-status.md)을 가짜 키움 서버로 검증한다. */
@SpringBootTest(classes = {SseHttpTestSupport.App.class, RealtimeSseTestSupport.RealtimeApp.class,
        RealtimeStatusHttpTest.FakeKiwoom.class}, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // 끊긴 회원 SSE를 하트비트 쓰기 실패로 빨리 알아채게 한다.
        properties = "trade101.sse.heartbeat-interval=30ms")
// 재연결 중단은 되돌릴 수 없는 상태이므로 테스트마다 공용 연결을 새로 만든다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class RealtimeStatusHttpTest extends RealtimeSseTestSupport {
    private static final String SERVICE = "service";
    private static final String ALICE = "member-1";
    private static final Duration QUIET = Duration.ofMillis(800);

    @Autowired KiwoomFakeRealtimeServer fake;
    @Autowired TestControls controls;
    @Autowired EndingEvents endings;

    @RegisterExtension
    final RealtimeFailureDiagnostics diagnostics =
            new RealtimeFailureDiagnostics(() -> controls.scheduler, () -> fake, () -> endings.reasons);

    static final class EndingEvents {
        private final List<String> reasons = new CopyOnWriteArrayList<>();

        @EventListener
        void closed(SseConnectionRegistry.Closed event) {
            reasons.add(event.audience().scope() + ":" + event.reason());
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeKiwoom {
        @Bean
        EndingEvents endingEvents() {
            return new EndingEvents();
        }

        // 공용 연결은 애플리케이션 준비 시점에 연결하므로 그 전에 가짜 서버를 고른다.
        @Bean(destroyMethod = "close")
        KiwoomFakeRealtimeServer fakeKiwoom(TestControls controls) throws Exception {
            var server = new KiwoomFakeRealtimeServer(controls.scheduler);
            controls.useFakeServer(server);
            return server;
        }
    }

    @Test
    @DisplayName("공용 연결이 한 번 끊겼다 복구되면 RECOVERING과 READY를 한 번씩 순서대로 보내고 최초 준비 때는 보내지 않는다")
    void publicSse_announcesRecoveringThenReadyOnce_connectionDroppedOnce() throws Exception {
        // given
        awaitServiceRegistrations(1);
        try (var stream = connect(request("/api/sse/public"))) {
            assertTrue(stream.frame().startsWith(": connected"));

            // when
            fake.dropAbruptly(SERVICE);

            // then
            assertStatus("RECOVERING", stream.event());
            assertStatus("READY", stream.event());
            assertThrows(TimeoutException.class, () -> stream.event(QUIET));
        }
    }

    @Test
    @DisplayName("복구 중 재시도가 여러 번 끊겨도 RECOVERING은 한 번만 보낸다")
    void publicSse_announcesRecoveringOnce_recoveryAttemptsFailRepeatedly() throws Exception {
        // given
        awaitServiceRegistrations(1);
        try (var stream = connect(request("/api/sse/public"))) {
            assertTrue(stream.frame().startsWith(": connected"));
            fake.ignoreNextResponse("REG");
            fake.rejectNextLogin("8005");

            // when
            fake.dropAbruptly(SERVICE);
            awaitServiceRegistrations(2);
            fake.dropAbruptly(SERVICE);

            // then
            assertStatus("RECOVERING", stream.event());
            assertStatus("READY", stream.event(Duration.ofSeconds(10)));
            assertEquals(3, awaitServiceRegistrations(3));
            assertThrows(TimeoutException.class, () -> stream.event(QUIET));
        }
    }

    @Test
    @DisplayName("복구 중에 새로 연 공용 SSE 하나에만 RECOVERING을 한 번 보낸다")
    void publicSse_sendsRecoveringToNewStreamOnly_streamOpenedWhileRecovering() throws Exception {
        // given
        awaitServiceRegistrations(1);
        try (var first = connect(request("/api/sse/public"))) {
            assertTrue(first.frame().startsWith(": connected"));
            var registration = fake.holdNextResponse(SERVICE, "REG");
            fake.dropAbruptly(SERVICE);
            assertStatus("RECOVERING", first.event());
            Runnable approveRegistration = registration.get(10, TimeUnit.SECONDS);

            // when
            try (var second = connect(request("/api/sse/public"))) {
                assertTrue(second.frame().startsWith(": connected"));
                assertStatus("RECOVERING", second.event());
                approveRegistration.run();

                // then
                assertStatus("READY", first.event());
                assertStatus("READY", second.event());
            }
        }
    }

    @Test
    @DisplayName("재연결을 중단해도 공용 SSE는 유지하고 READY를 보내지 않는다")
    void publicSse_staysOpenWithoutReady_reconnectGivenUp() throws Exception {
        // given
        awaitServiceRegistrations(1);
        try (var stream = connect(request("/api/sse/public"))) {
            assertTrue(stream.frame().startsWith(": connected"));
            fake.rejectNextLogin("1");

            // when
            fake.dropAbruptly(SERVICE);

            // then
            assertStatus("RECOVERING", stream.event());
            // 스트림이 끝났다면 시간 초과가 아니라 종료 예외가 난다.
            assertThrows(TimeoutException.class, () -> stream.event(Duration.ofSeconds(3)));
            assertEquals(2, fake.openedConnections(SERVICE));
        }
    }

    @Test
    @DisplayName("공용 연결 상태는 회원 SSE로 보내지 않는다")
    void memberSse_receivesNoPublicStatus_publicConnectionRecovers() throws Exception {
        // given
        awaitServiceRegistrations(1);
        try (var publicStream = connect(request("/api/sse/public")); var member = member("alice")) {
            assertTrue(publicStream.frame().startsWith(": connected"));
            assertTrue(member.frame().startsWith(": connected"));

            // when
            fake.dropAbruptly(SERVICE);

            // then
            assertStatus("RECOVERING", publicStream.event());
            assertStatus("READY", publicStream.event());
            assertThrows(TimeoutException.class, () -> member.event(QUIET));
        }
    }

    @Test
    @DisplayName("회원 연결이 복구되면 그 회원 SSE에만 RECOVERING과 READY를 보내고 복구 중 구독 변경은 409다")
    void memberSse_announcesRecoveryAndRejectsChanges_memberConnectionDropped() throws Exception {
        // given
        try (var alice = member("alice"); var bob = member("bob"); var publicly = connect(request("/api/sse/public"))) {
            assertTrue(alice.frame().startsWith(": connected"));
            assertTrue(bob.frame().startsWith(": connected"));
            assertTrue(publicly.frame().startsWith(": connected"));
            firstSubscription("alice", SYMBOL);
            var login = holdNextLogin();

            // when
            fake.dropAbruptly(ALICE);
            assertStatus("RECOVERING", alice.event());
            var subscribe = change("alice", "000660", true);
            var unsubscribe = change("alice", SYMBOL, false);
            login.get(5, TimeUnit.SECONDS).run();
            assertStatus("READY", alice.event());
            fake.sendReal(ALICE, fixture("0B"));

            // then
            assertNotReady(subscribe);
            assertNotReady(unsubscribe);
            // 복구 중 해제는 거절됐으므로 해제를 요청한 종목도 다시 등록돼 시세가 온다.
            assertEquals(SYMBOL, alice.event().data().path("stockCode").asText());
            assertThrows(TimeoutException.class, () -> bob.event(QUIET));
            assertThrows(TimeoutException.class, () -> publicly.event(QUIET));
        }
    }

    @Test
    @DisplayName("복구 중 다시 연 회원 SSE는 RECOVERING을 한 번 받고 이어서 READY를 받는다")
    void memberSse_receivesRecoveringOnce_reopenedWhileRecovering() throws Exception {
        // given
        var first = member("alice");
        assertTrue(first.frame().startsWith(": connected"));
        firstSubscription("alice", SYMBOL);
        var login = holdNextLogin();
        fake.dropAbruptly(ALICE);
        assertStatus("RECOVERING", first.event());
        var detached = registry.currentMemberStream(1);
        first.close();
        awaitDetached(detached);

        // when
        try (var reopened = member("alice")) {
            assertTrue(reopened.frame().startsWith(": connected"));
            assertStatus("RECOVERING", reopened.event());
            login.get(5, TimeUnit.SECONDS).run();

            // then
            assertStatus("READY", reopened.event());
            fake.sendReal(ALICE, fixture("0B"));
            assertEquals(SYMBOL, reopened.event().data().path("stockCode").asText());
            assertEquals(2, fake.openedConnections(ALICE));
        }
    }

    private CompletableFuture<Runnable> holdNextLogin() {
        // 가짜 서버의 요청 횟수 창은 수동 시계로 움직이므로, 앞선 REG를 창 밖으로 보낸다.
        controls.scheduler.advance(Duration.ofSeconds(2));
        return fake.holdNextResponse(ALICE, "LOGIN");
    }

    private void awaitDetached(SseConnectionRegistry.MemberStream stream) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(4).toNanos();
        while (stream.closedAt() == null && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertNotNull(stream.closedAt());
    }

    private static void assertNotReady(java.net.http.HttpResponse<String> response) {
        assertEquals(409, response.statusCode());
        assertTrue(response.body().contains("REALTIME_SUBSCRIPTION_NOT_READY"));
    }

    private long awaitServiceRegistrations(int expected) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        long count = 0;
        while (System.nanoTime() < deadline) {
            count = fake.commands().stream()
                    .filter(command -> SERVICE.equals(command.appKey()) && "REG".equals(command.operation()))
                    .count();
            if (count >= expected) {
                return count;
            }
            Thread.sleep(10);
        }
        fail("공용 REG가 " + expected + "건 오지 않았습니다. 받은 건수 " + count);
        return count;
    }

    private static void assertStatus(String expected, Event event) {
        assertEquals("realtime-status", event.name());
        assertEquals(expected, event.data().path("status").asText());
        assertEquals(1, event.data().size());
    }
}
