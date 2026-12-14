package com.trade101.global.sse;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.trade101.global.event.EventAudience;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.concurrent.ScheduledThreadPoolExecutor;

public final class QueuedMemberStream implements AutoCloseable {
    private final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1);
    private final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
    private final TestOutput output = new TestOutput();
    private final SseConnectionRegistry registry;
    private final SseConnectionRegistry.MemberStream stream;

    public QueuedMemberStream(SseConnectionRegistry registry, SseMemberIdentity identity,
            HttpServletRequest request) throws IOException {
        this.registry = registry;
        var owner = identity.authenticatedOwner(request).orElseThrow();
        var async = mock(AsyncContext.class);
        var response = mock(HttpServletResponse.class);
        when(request.startAsync()).thenReturn(async);
        when(response.getOutputStream()).thenReturn(output);
        doAnswer(call -> {
            tasks.add(call.getArgument(0));
            return null;
        }).when(async).start(any());
        var transport = new SseTransport(registry,
                new SseProperties(Duration.ofSeconds(15), Duration.ofMinutes(1), 64, 16384),
                timer, System::nanoTime);
        transport.open(request, response, EventAudience.member(owner.memberId()), owner, null,
                identity.streamAuthorization(request));
        stream = registry.currentMemberStream(owner.memberId());
        drain();
    }

    public SseConnectionRegistry.MemberStream stream() {
        return stream;
    }

    public String allowWrites() throws IOException {
        output.ready = true;
        output.listener.onWritePossible();
        drain();
        return output.bytes.toString(StandardCharsets.UTF_8);
    }

    private void drain() {
        while (!tasks.isEmpty()) {
            tasks.removeFirst().run();
        }
    }

    @Override
    public void close() {
        registry.closeMemberStream(stream);
        timer.shutdownNow();
    }

    private static final class TestOutput extends ServletOutputStream {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        boolean ready;
        WriteListener listener;

        @Override public boolean isReady() { return ready; }
        @Override public void setWriteListener(WriteListener listener) { this.listener = listener; }
        @Override public void write(int value) { bytes.write(value); }
    }
}
