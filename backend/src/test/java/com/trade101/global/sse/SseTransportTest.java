package com.trade101.global.sse;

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
        }
    }
}
