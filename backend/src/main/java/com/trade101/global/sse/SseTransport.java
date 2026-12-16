package com.trade101.global.sse;

import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.event.EventAudience;
import com.trade101.global.sse.SseConnectionRegistry.End;
import com.trade101.global.sse.SseMemberIdentity.Decision;
import com.trade101.global.sse.SseMemberIdentity.StreamAuthorization;
import com.trade101.global.observability.StockChartTrace;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.BooleanSupplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@EnableConfigurationProperties(SseProperties.class)
class SseTransport {
    private static final byte[] CONNECTED = ": connected\n\n".getBytes(StandardCharsets.UTF_8);
    private static final byte[] HEARTBEAT = ": heartbeat\n\n".getBytes(StandardCharsets.UTF_8);

    private static final byte[] DETAIL_EVENT = "event: stock-detail-".getBytes(StandardCharsets.US_ASCII);

    private final SseConnectionRegistry registry;
    private final SseProperties properties;
    private final ScheduledThreadPoolExecutor timer;
    private final LongSupplier nanoTime;
    private final MeterRegistry meters;

    @Autowired
    SseTransport(SseConnectionRegistry registry, SseProperties properties, ObjectProvider<MeterRegistry> meters) {
        this(registry, properties, new ScheduledThreadPoolExecutor(2, task -> {
            var thread = new Thread(task, "trade101-sse-timer");
            thread.setDaemon(true);
            return thread;
        }), System::nanoTime, meters.getIfAvailable());
    }

    SseTransport(SseConnectionRegistry registry, SseProperties properties,
            ScheduledThreadPoolExecutor timer, LongSupplier nanoTime) {
        this(registry, properties, timer, nanoTime, null);
    }

    private SseTransport(SseConnectionRegistry registry, SseProperties properties,
            ScheduledThreadPoolExecutor timer, LongSupplier nanoTime, MeterRegistry meters) {
        this.registry = registry;
        this.properties = properties;
        this.timer = timer;
        this.nanoTime = nanoTime;
        this.meters = meters;
        timer.setRemoveOnCancelPolicy(true);
    }

    private boolean detailFrame(byte[] bytes) {
        return bytes.length >= DETAIL_EVENT.length && java.util.Arrays.equals(
                bytes, 0, DETAIL_EVENT.length, DETAIL_EVENT, 0, DETAIL_EVENT.length);
    }

    private void recordDetail(Frame frame, String phase, long elapsedNanos) {
        StockChartTrace.duration(frame.traceId(), phase, elapsedNanos);
        if (meters != null && elapsedNanos >= 0) {
            meters.timer("stock.detail.phase", "phase", phase).record(elapsedNanos, TimeUnit.NANOSECONDS);
        }
    }

    void open(HttpServletRequest request, HttpServletResponse response, EventAudience audience) {
        var owner = audience.memberId() == null ? null : new SseMemberIdentity.Owner(audience.memberId(), "");
        open(request, response, audience, owner, null);
    }

    void open(HttpServletRequest request, HttpServletResponse response, EventAudience audience,
            SseMemberIdentity.Owner owner, SseConnectionRegistry.MemberRegistration registration) {
        open(request, response, audience, owner, registration, () -> true);
    }

    void open(HttpServletRequest request, HttpServletResponse response, EventAudience audience,
            SseMemberIdentity.Owner owner, SseConnectionRegistry.MemberRegistration registration,
            BooleanSupplier authorized) {
        var session = new Session(audience, owner, authorized, "true".equals(request.getParameter("stockDetail")));
        registry.register(session.connection, registration);
        try {
            session.open(request, response);
        } catch (IOException | RuntimeException failure) {
            if (response.isCommitted()) {
                session.end(End.WRITE_FAILED);
            } else {
                session.end(End.WRITE_FAILED, null, false);
                throw new BusinessException(ErrorCode.SSE_INITIALIZATION_FAILED);
            }
        }
    }

    @PreDestroy
    @EventListener(ContextClosedEvent.class)
    void shutdown() {
        registry.stop().forEach(SseConnectionRegistry.Connection::shutdown);
        timer.shutdownNow();
    }

    private record Frame(byte[] bytes, long queuedAt, BooleanSupplier current, String traceId, boolean terminal) {
        Frame(byte[] bytes, long queuedAt, BooleanSupplier current, String traceId) {
            this(bytes, queuedAt, current, traceId, false);
        }
    }

    private final class Session implements WriteListener, AsyncListener {
        private final SseConnectionRegistry.Connection connection;
        private final StreamAuthorization authorized;
        private final Deque<Frame> frames = new ArrayDeque<>();
        private AsyncContext async;
        private ServletOutputStream output;
        private volatile SseTomcatConfiguration.Abort abort;
        private ScheduledFuture<?> deadline;
        private ScheduledFuture<?> heartbeat;
        private long lastWrite;
        private boolean closed;
        private boolean started;
        private boolean overflowed;
        private boolean terminalQueued;
        private boolean requested;
        private boolean draining;

        // 아래 두 값은 단일 출력 작업만 접근한다. 준비가 해제되면 같은 프레임의 flush부터 재개한다.
        private boolean written;
        private boolean flushed;
        private long frameWriteStarted;

        Session(EventAudience audience, SseMemberIdentity.Owner owner, BooleanSupplier authorized, boolean detail) {
            this.authorized = authorized instanceof StreamAuthorization stream ? stream : authorized::getAsBoolean;
            this.connection = new SseConnectionRegistry.Connection(audience, owner, this::enqueueFrame, this::signal,
                    () -> end(End.SHUTDOWN), () -> end(End.REPLACED), this::enqueueTerminal);
            this.lastWrite = nanoTime.getAsLong();
            frames.add(new Frame(CONNECTED, lastWrite, () -> true, null));
            if (owner != null && detail) {
                byte[] frame = ("event: stock-detail-stream\ndata: {\"streamEpoch\":\"" + connection.id()
                        + "\"}\n\n").getBytes(StandardCharsets.UTF_8);
                frames.add(new Frame(frame, lastWrite, () -> true, null));
            }
        }

        void open(HttpServletRequest request, HttpServletResponse response) throws IOException {
            synchronized (this) {
                if (closed) {
                    throw new IllegalStateException("SSE session already ended");
                }
                abort = SseTomcatConfiguration.abortFor(request);
                async = request.startAsync();
                async.setTimeout(0L);
                async.addListener(this);
                response.setContentType("text/event-stream");
                response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                response.setHeader("Cache-Control", "no-store");
                output = response.getOutputStream();
                output.setWriteListener(this);
                started = true;
                armDeadline();
            }
            signal(true);
        }

        private void enqueueFrame(byte[] bytes, BooleanSupplier current) {
            synchronized (this) {
                if (closed || overflowed || terminalQueued || connection.revoked()) {
                    return;
                }
                if (bytes.length > properties.maxFrameBytes() || frames.size() >= properties.maxPendingFrames()) {
                    overflowed = true;
                } else {
                    enqueue(bytes, current);
                }
            }
        }

        private void enqueueTerminal(byte[] bytes) {
            synchronized (this) {
                if (closed || terminalQueued || connection.revoked()) {
                    return;
                }
                terminalQueued = true;
                if (bytes.length > properties.maxFrameBytes() || frames.size() >= properties.maxPendingFrames()) {
                    overflowed = true;
                } else {
                    frames.add(new Frame(bytes, nanoTime.getAsLong(), () -> true, null, true));
                    if (started && frames.size() == 1) {
                        armDeadline();
                    }
                }
            }
            signal();
        }

        private void heartbeat() {
            synchronized (this) {
                if (closed || overflowed || connection.revoked() || !frames.isEmpty()
                        || nanoTime.getAsLong() - lastWrite < properties.heartbeatInterval().toNanos()) {
                    return;
                }
                enqueue(HEARTBEAT, () -> true);
            }
            signal();
        }

        private void enqueue(byte[] bytes, BooleanSupplier current) {
            frames.add(new Frame(bytes, nanoTime.getAsLong(), current, StockChartTrace.current()));
            if (started && frames.size() == 1) {
                armDeadline();
            }
        }

        private void armDeadline() {
            Frame frame = frames.peek();
            if (frame != null) {
                long delay = properties.writeTimeout().toNanos() - (nanoTime.getAsLong() - frame.queuedAt());
                deadline = timer.schedule(() -> {
                    end(End.TIMEOUT, frame);
                }, Math.max(0, delay), TimeUnit.NANOSECONDS);
            }
        }

        private void signal() {
            signal(false);
        }

        private void signal(boolean initializing) {
            AsyncContext context;
            synchronized (this) {
                if (closed || !started) {
                    return;
                }
                requested = true;
                if (draining) {
                    return;
                }
                draining = true;
                context = async;
            }
            try {
                context.start(this::drain);
            } catch (IllegalStateException failure) {
                if (initializing) {
                    throw failure;
                }
                end(End.WRITE_FAILED);
            }
        }

        private void drain() {
            try {
                while (takeSignal()) {
                    if (isOverflowed()) {
                        end(End.QUEUE_FULL);
                        return;
                    }
                    writeReadyFrames();
                }
            } catch (IOException | RuntimeException failure) {
                end(End.WRITE_FAILED);
            }
        }

        private synchronized boolean takeSignal() {
            if (closed || !requested) {
                draining = false;
                return false;
            }
            requested = false;
            return true;
        }

        private void writeReadyFrames() throws IOException {
            Frame frame;
            while ((frame = head()) != null) {
                if (nanoTime.getAsLong() - frame.queuedAt() >= properties.writeTimeout().toNanos()) {
                    end(End.TIMEOUT, frame);
                    return;
                }
                if (!output.isReady() || connection.revoked()) {
                    return;
                }
                // 쓰기가 끝난 프레임의 flush 재개 시 완료 콜백은 다시 실행하지 않는다.
                var decision = authorized.beforeWrite(written ? () -> true : frame.current());
                if (decision == null || decision == Decision.CLOSE) {
                    end(End.SHUTDOWN);
                    return;
                }
                if (decision == Decision.DISCARD) {
                    if (frame.terminal()) {
                        end(End.SHUTDOWN, frame);
                        return;
                    }
                    sent(frame);
                    continue;
                }
                if (connection.revoked()) {
                    return;
                }
                if (!written) {
                    frameWriteStarted = nanoTime.getAsLong();
                    if ((meters != null || frame.traceId() != null) && detailFrame(frame.bytes())) {
                        recordDetail(frame, "sse_queue", frameWriteStarted - frame.queuedAt());
                    }
                    output.write(frame.bytes());
                    written = true;
                }
                if (!output.isReady() || connection.revoked()) {
                    return;
                }
                if (!flushed) {
                    output.flush();
                    flushed = true;
                }
                if (!output.isReady()) {
                    return;
                }
                if ((meters != null || frame.traceId() != null) && detailFrame(frame.bytes())) {
                    recordDetail(frame, "sse_write_flush", nanoTime.getAsLong() - frameWriteStarted);
                }
                if (frame.terminal()) {
                    // 종료 상태를 flush한 뒤에만 응답을 닫는다.
                    end(End.SHUTDOWN, frame, false);
                    return;
                }
                sent(frame);
                written = false;
                flushed = false;
            }
        }

        private synchronized boolean isOverflowed() {
            return overflowed;
        }

        private synchronized Frame head() {
            if (closed || overflowed || connection.revoked()) {
                return null;
            }
            if (frames.isEmpty()) {
                byte[] initial = connection.pollInitial();
                if (initial != null) {
                    if (initial.length > properties.maxFrameBytes()) {
                        overflowed = true;
                        requested = true;
                        return null;
                    }
                    enqueue(initial, () -> true);
                }
            }
            return frames.peek();
        }

        private void sent(Frame frame) {
            synchronized (this) {
                if (closed || frames.peek() != frame) {
                    return;
                }
                long now = nanoTime.getAsLong();
                if (now - frame.queuedAt() < properties.writeTimeout().toNanos()) {
                    frames.remove();
                    lastWrite = now;
                    if (frame.bytes() == CONNECTED) {
                        connection.firstFrameSent();
                    }
                    deadline.cancel(false);
                    deadline = null;
                    armDeadline();
                    if (heartbeat != null) {
                        heartbeat.cancel(false);
                    }
                    long interval = properties.heartbeatInterval().toNanos();
                    heartbeat = timer.schedule(this::heartbeat, interval, TimeUnit.NANOSECONDS);
                    return;
                }
            }
            end(End.TIMEOUT, frame);
        }

        private boolean end(End reason) {
            return end(reason, null);
        }

        private boolean end(End reason, Frame expected) {
            return end(reason, expected, reason != End.COMPLETED);
        }

        private boolean end(End reason, Frame expected, boolean abortWrites) {
            AsyncContext context;
            SseTomcatConfiguration.Abort transportAbort;
            synchronized (this) {
                if (closed || (expected != null && frames.peek() != expected)) {
                    return false;
                }
                closed = true;
                frames.clear();
                if (deadline != null) {
                    deadline.cancel(false);
                    deadline = null;
                }
                if (heartbeat != null) {
                    heartbeat.cancel(false);
                    heartbeat = null;
                }
                context = async;
                transportAbort = abort;
            }
            if (transportAbort != null && abortWrites) {
                transportAbort.discardPendingWrites();
            }
            if (context != null && reason != End.COMPLETED) {
                complete(context);
            }
            registry.remove(connection, reason);
            return true;
        }

        private void complete(AsyncContext context) {
            try {
                context.complete();
            } catch (IllegalStateException ignored) {
                // 컨테이너가 먼저 요청을 완료했을 수 있다.
            }
        }

        @Override
        public void onWritePossible() {
            signal();
        }

        @Override
        public void onError(Throwable failure) {
            end(End.WRITE_FAILED);
        }

        @Override
        public void onComplete(AsyncEvent event) {
            if (abort != null) {
                abort.release();
            }
            end(End.COMPLETED);
        }

        @Override
        public void onTimeout(AsyncEvent event) {
            end(End.TIMEOUT);
        }

        @Override
        public void onError(AsyncEvent event) {
            if (!end(End.WRITE_FAILED)) {
                complete(event.getAsyncContext());
            }
        }

        @Override
        public void onStartAsync(AsyncEvent event) {
        }
    }
}
