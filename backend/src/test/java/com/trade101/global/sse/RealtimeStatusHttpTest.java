package com.trade101.global.sse;

import com.trade101.infra.kiwoom.support.KiwoomFakeRealtimeServer;
import java.time.Duration;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.annotation.DirtiesContext;

import static org.junit.jupiter.api.Assertions.*;

/** 키움 연결 상태를 SSE로 알리는 계약(contracts/sse-realtime-status.md)을 가짜 키움 서버로 검증한다. */
@SpringBootTest(classes = {SseHttpTestSupport.App.class, RealtimeSseTestSupport.RealtimeApp.class,
        RealtimeStatusHttpTest.FakeKiwoom.class}, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
// 재연결 중단은 되돌릴 수 없는 상태이므로 테스트마다 공용 연결을 새로 만든다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class RealtimeStatusHttpTest extends RealtimeSseTestSupport {
    private static final String SERVICE = "service";
    private static final Duration QUIET = Duration.ofMillis(800);

    @Autowired KiwoomFakeRealtimeServer fake;

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeKiwoom {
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
            fake.ignoreNextResponse("REG");
            fake.dropAbruptly(SERVICE);
            assertStatus("RECOVERING", first.event());
            awaitServiceRegistrations(2);

            // when
            try (var second = connect(request("/api/sse/public"))) {
                assertTrue(second.frame().startsWith(": connected"));
                assertStatus("RECOVERING", second.event());
                fake.dropAbruptly(SERVICE);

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
