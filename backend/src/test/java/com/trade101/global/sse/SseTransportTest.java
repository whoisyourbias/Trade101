package com.trade101.global.sse;

import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSseSessionIdentity;
import com.trade101.global.error.BusinessException;
import com.trade101.global.event.EventAudience;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SseTransportTest {
    @Test
    @DisplayName("출력 준비가 해제되면 flush 재개 때 세션만 재검사하고 프레임을 다시 쓰지 않는다")
    void open_rechecksOnlySession_resumingFlush() throws Exception {
        // given
        try (var fixture = new Fixture(4, false)) {
            var streamChecks = new AtomicLong();
            var frameChecks = new AtomicLong();
            fixture.transport.open(fixture.request, fixture.response, EventAudience.member(7),
                    new SseMemberIdentity.Owner(7, "session"), null, () -> streamChecks.incrementAndGet() <= 3);
            fixture.output.ready = true;
            fixture.pump();
            fixture.output.pauseAfterWrite = true;
            var stream = fixture.registry.currentMemberStream(7);
            fixture.registry.sendToMember(7, stream.id(), "complete".getBytes(StandardCharsets.UTF_8),
                    () -> frameChecks.incrementAndGet() == 1);
            fixture.pump();
            assertFalse(fixture.output.ready);

            // when
            fixture.output.ready = true;
            fixture.output.listener.onWritePossible();
            fixture.pump();

            // then
            assertEquals(3, streamChecks.get());
            assertEquals(1, frameChecks.get());
            assertEquals(": connected\n\ncomplete", fixture.output.bytes.toString(StandardCharsets.UTF_8));
            assertNotNull(fixture.registry.currentMemberStream(7));
        }
    }

    @Test
    @DisplayName("동일 세션의 연결 검사는 쓰기마다 인증을 포함하고 다른 세션과 만료된 인증을 거절한다")
    void open_rechecksConnectionPerWrite_sameSessionThenRevoked() throws Exception {
        // given
        try (var fixture = new Fixture(8, false)) {
            var sessions = mock(MemberSessionService.class);
            var identity = new MemberSessionService.Identity(7, 1, "session");
            var other = new MemberSessionService.Identity(7, 1, "other");
            var changed = new MemberSessionService.Identity(7, 2, "session");
            var member = new MemberSseSessionIdentity(sessions, fixture.registry, event -> {});
            when(fixture.request.getUserPrincipal()).thenReturn(
                    new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(identity, null, List.of()));
            when(sessions.isCurrent(identity)).thenReturn(true);
            when(sessions.isCurrentConnection(identity, 4L)).thenReturn(true, true, false);
            when(sessions.isCurrentConnection(other, 4L)).thenReturn(true);
            when(sessions.isCurrentConnection(changed, 4L)).thenReturn(true);
            var owner = new SseMemberIdentity.Owner(7, "session");
            fixture.transport.open(fixture.request, fixture.response, EventAudience.member(7), owner, null,
                    member.streamAuthorization(fixture.request));
            var stream = fixture.registry.currentMemberStream(7);
            var valid = new AtomicLong();
            var guarded = new MemberSseSessionIdentity.ConnectionFrame(sessions, identity, 4L,
                    () -> valid.incrementAndGet() == 1, ignored -> {});
            var bytes = "part".getBytes(StandardCharsets.UTF_8);
            fixture.registry.sendBatchToMember(7, stream.id(), List.of(bytes, bytes, bytes), guarded);
            for (var stale : List.of(other, changed)) {
                fixture.registry.sendToMember(7, stream.id(), bytes,
                        new MemberSseSessionIdentity.ConnectionFrame(sessions, stale, 4L, () -> true, ignored -> {}));
            }

            // when
            fixture.output.ready = true;
            fixture.pump();

            // then
            assertEquals(": connected\n\npart", fixture.output.bytes.toString(StandardCharsets.UTF_8));
            assertEquals(2, valid.get());
            verify(sessions, times(3)).isCurrentConnection(identity, 4L);
            verify(sessions, never()).isCurrentConnection(other, 4L);
            verify(sessions, never()).isCurrentConnection(changed, 4L);
            // 연결 안내와 거절된 네 프레임만 스트림 단독 검사가 필요하다.
            verify(sessions, times(5)).isCurrent(identity);
            assertNotNull(fixture.registry.currentMemberStream(7));

            when(sessions.isCurrent(identity)).thenReturn(false);
            fixture.registry.sendToMember(7, stream.id(), bytes, guarded);
            fixture.pump();
            assertNull(fixture.registry.currentMemberStream(7));
            assertEquals(": connected\n\npart", fixture.output.bytes.toString(StandardCharsets.UTF_8));
        }
    }

    @Test
    @DisplayName("이력은 페이지당 한 번 입장하고 전송 직전마다 권한을 잃은 조각과 완료를 버린다")
    void publishHistory_checksEachWrite_authorizationLostAfterFirstPart() throws Exception {
        // given
        try (var fixture = new Fixture(8, false)) {
            fixture.transport.open(fixture.request, fixture.response, EventAudience.member(7));
            var stream = fixture.registry.currentMemberStream(7);
            var publisher = new SseEventPublisher(fixture.registry, new tools.jackson.databind.json.JsonMapper());
            var checks = new AtomicLong();
            var parts = java.util.stream.IntStream.range(0, 6).mapToObj(index -> Map.of("index", index)).toList();

            // when
            publisher.publishHistory(7, stream.id(), parts, Map.of("partCount", 6), () -> checks.incrementAndGet() <= 2);
            fixture.pump();
            assertEquals(1, checks.get());
            fixture.output.ready = true;
            fixture.output.listener.onWritePossible();
            fixture.pump();

            // then
            assertEquals(8, checks.get());
            assertEquals(": connected\n\nevent: stock-detail-history-part\ndata: {\"index\":0}\n\n",
                    fixture.output.bytes.toString(StandardCharsets.UTF_8));
        }
    }

    @Test
    @DisplayName("이력 입장이 거절되면 완료를 등록하지 않고 승인된 빈 페이지는 완료만 보낸다")
    void publishHistory_sendsOnlyAuthorizedCompletion_emptyPage() throws Exception {
        // given
        try (var fixture = new Fixture(4, false)) {
            fixture.transport.open(fixture.request, fixture.response, EventAudience.member(7));
            var stream = fixture.registry.currentMemberStream(7);
            var publisher = new SseEventPublisher(fixture.registry, new tools.jackson.databind.json.JsonMapper());

            // when
            publisher.publishHistory(7, stream.id(), List.of(), Map.of("rejected", 1), () -> false);
            publisher.publishHistory(7, stream.id(), List.of(), Map.of("barCount", 0), () -> true);
            fixture.output.ready = true;
            fixture.pump();

            // then
            assertEquals(": connected\n\nevent: stock-detail-history-complete\ndata: {\"barCount\":0}\n\n",
                    fixture.output.bytes.toString(StandardCharsets.UTF_8));
        }
    }

    @Test
    @DisplayName("출력이 다시 준비되면 대기한 프레임을 순서대로 보낸다")
    void open_drainsInOrder_outputBecomesReady() throws Exception {
        // given
        try (var fixture = new Fixture(4)) {
            fixture.connection().send("first".getBytes(StandardCharsets.UTF_8));
            fixture.connection().send("second".getBytes(StandardCharsets.UTF_8));
            fixture.pump();
            assertEquals(0, fixture.output.bytes.size());

            // when
            fixture.output.ready = true;
            fixture.output.listener.onWritePossible();
            fixture.pump();

            // then
            assertEquals(": connected\n\nfirstsecond", fixture.output.bytes.toString(StandardCharsets.UTF_8));
            verify(fixture.async).setTimeout(0L);
            verify(fixture.async, never()).complete();
        }
    }

    @Test
    @DisplayName("출력을 기다리던 프레임은 전송 직전에 권한이 바뀌면 폐기한다")
    void open_discardsQueuedFrame_whenAuthorizationChangesBeforeWrite() throws Exception {
        var authorized = new java.util.concurrent.atomic.AtomicBoolean(true);
        try (var fixture = new Fixture(4, false)) {
            fixture.transport.open(fixture.request, fixture.response, EventAudience.member(7));
            var stream = fixture.registry.currentMemberStream(7);
            fixture.registry.sendToMember(7, stream.id(), "protected-frame".getBytes(StandardCharsets.UTF_8),
                    authorized::get);
            fixture.pump();
            assertEquals(0, fixture.output.bytes.size());

            authorized.set(false);
            fixture.output.ready = true;
            fixture.output.listener.onWritePossible();
            fixture.pump();

            assertEquals(": connected\n\n", fixture.output.bytes.toString(StandardCharsets.UTF_8));
        }
    }

    @Test
    @DisplayName("전송 기한이 지난 연결은 정리하고 이전 출력 콜백은 무시한다")
    void open_closesOnce_readyRemainsFalseUntilDeadline() throws Exception {
        // given
        try (var fixture = new Fixture(4)) {
            fixture.pump();

            // when
            fixture.clock.set(Duration.ofMillis(100).toNanos());
            var deadline = fixture.scheduled.poll(2, TimeUnit.SECONDS);
            assertNotNull(deadline);
            deadline.run();
            fixture.output.listener.onError(new IOException());

            // then
            fixture.assertClosed(SseConnectionRegistry.End.TIMEOUT);
        }
    }

    @Test
    @DisplayName("큐 한도를 초과한 연결만 종료한다")
    void open_closesOverflowedConnection_queueFull() throws Exception {
        // given
        try (var fixture = new Fixture(1)) {
            // when
            fixture.connection().send(new byte[] {1});
            fixture.pump();

            // then
            fixture.assertClosed(SseConnectionRegistry.End.QUEUE_FULL);
        }
    }

    @Test
    @DisplayName("출력 쓰기 실패가 발생하면 비동기 요청과 등록을 함께 정리한다")
    void open_releasesResources_outputWriteFails() throws Exception {
        // given
        try (var fixture = new Fixture(4)) {
            fixture.output.ready = true;
            fixture.output.failed = true;

            // when
            fixture.pump();

            // then
            fixture.assertClosed(SseConnectionRegistry.End.WRITE_FAILED);
        }
    }

    @Test
    @DisplayName("컨테이너가 종료한 연결은 다시 완료하지 않고 예약 작업을 해제한다")
    void open_doesNotCompleteAgain_containerAlreadyCompleted() throws Exception {
        // given
        try (var fixture = new Fixture(4)) {
            var listener = ArgumentCaptor.forClass(AsyncListener.class);
            verify(fixture.async).addListener(listener.capture());

            // when
            listener.getValue().onComplete(new AsyncEvent(fixture.async));

            // then
            assertTrue(fixture.registry.connections(EventAudience.service()).isEmpty());
            assertEquals(SseConnectionRegistry.End.COMPLETED,
                    assertInstanceOf(SseConnectionRegistry.Closed.class, fixture.events.get(1)).reason());
            assertTrue(fixture.timer.getQueue().isEmpty());
            verify(fixture.async, never()).complete();
        }
    }

    @Test
    @DisplayName("첫 출력 작업 등록이 실패하면 예약을 해제하고 응답 오류를 전달한다")
    void open_releasesRegisteredConnection_initialSchedulingFails() throws Exception {
        // given
        try (var fixture = new Fixture(4, false)) {
            doThrow(new IllegalStateException("test failure")).when(fixture.async).start(any());

            // when
            assertThrows(BusinessException.class, fixture::open);

            // then
            fixture.assertClosed(SseConnectionRegistry.End.WRITE_FAILED);
        }
    }

    @Test
    @DisplayName("응답 헤더가 전송된 뒤 초기화에 실패하면 연결만 정리한다")
    void open_preservesCommittedResponse_setupFailsAfterCommit() throws Exception {
        // given
        try (var fixture = new Fixture(4, false)) {
            when(fixture.response.isCommitted()).thenReturn(true);
            when(fixture.response.getOutputStream()).thenThrow(new IOException("test failure"));

            // when
            assertDoesNotThrow(fixture::open);

            // then
            verify(fixture.response, never()).resetBuffer();
            fixture.assertClosed(SseConnectionRegistry.End.WRITE_FAILED);
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final AtomicLong clock = new AtomicLong();
        private final LinkedBlockingQueue<Runnable> pending = new LinkedBlockingQueue<>();
        private final LinkedBlockingQueue<Runnable> scheduled = new LinkedBlockingQueue<>();
        private final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1) {
            @Override
            public ScheduledFuture<?> schedule(Runnable work, long delay, TimeUnit unit) {
                scheduled.add(work);
                return super.schedule(work, 1, TimeUnit.DAYS);
            }
        };
        private final ArrayList<Object> events = new ArrayList<>();
        private final SseConnectionRegistry registry = new SseConnectionRegistry(events::add);
        private final AsyncContext async = mock(AsyncContext.class);
        private final Output output = new Output();
        private final HttpServletRequest request = mock(HttpServletRequest.class);
        private final HttpServletResponse response = mock(HttpServletResponse.class);
        private final SseTransport transport;

        Fixture(int limit) throws Exception {
            this(limit, true);
        }

        Fixture(int limit, boolean openImmediately) throws Exception {
            when(request.startAsync()).thenReturn(async);
            when(response.getOutputStream()).thenReturn(output);
            doAnswer(call -> {
                pending.add(call.getArgument(0));
                return null;
            }).when(async).start(any());
            transport = new SseTransport(registry,
                    new SseProperties(Duration.ofSeconds(15), Duration.ofMillis(100), limit, 16384),
                    timer, clock::get);
            if (openImmediately) {
                open();
            }
        }

        void open() {
            transport.open(request, response, EventAudience.service());
        }

        void pump() throws Exception {
            var action = pending.poll(2, TimeUnit.SECONDS);
            assertNotNull(action);
            action.run();
        }

        SseConnectionRegistry.Connection connection() {
            return registry.connections(EventAudience.service()).get(0);
        }

        void assertClosed(SseConnectionRegistry.End end) {
            assertTrue(registry.connections(EventAudience.service()).isEmpty());
            assertEquals(2, events.size());
            assertEquals(end, assertInstanceOf(SseConnectionRegistry.Closed.class, events.get(1)).reason());
            verify(async).complete();
            assertTrue(timer.getQueue().isEmpty());
        }

        @Override
        public void close() {
            transport.shutdown();
        }
    }

    private static final class Output extends ServletOutputStream {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private boolean ready;
        private boolean failed;
        private boolean pauseAfterWrite;
        private WriteListener listener;

        @Override
        public boolean isReady() {
            return ready;
        }

        @Override
        public void setWriteListener(WriteListener listener) {
            this.listener = listener;
        }

        @Override
        public void write(int value) throws IOException {
            if (failed) {
                throw new IOException("test write failure");
            }
            bytes.write(value);
            if (pauseAfterWrite) {
                ready = false;
            }
        }
    }
}
