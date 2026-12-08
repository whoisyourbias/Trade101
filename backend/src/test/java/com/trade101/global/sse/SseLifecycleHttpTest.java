package com.trade101.global.sse;

import com.trade101.global.event.EventAudience;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import java.io.BufferedInputStream;
import java.io.EOFException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = {SseHttpTestSupport.App.class, SseLifecycleHttpTest.ProbeConfiguration.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"trade101.sse.heartbeat-interval=60ms", "trade101.sse.write-timeout=750ms",
                "trade101.sse.max-pending-frames=512"})
class SseLifecycleHttpTest extends SseHttpTestSupport {
    @Autowired
    SseConnectionRegistry registry;

    @Autowired
    SseEventPublisher publisher;

    @Autowired
    Probe probe;

    @Test
    @DisplayName("정상 연결은 여러 heartbeat 동안 유지되고 단절되면 정리한다")
    void stream_survivesHeartbeatsThenReleasesResources_healthyClient() throws Exception {
        // given
        var audience = EventAudience.service();
        UUID id;
        try (var stream = connect(request("/api/sse/public"))) {
            assertEquals(": connected\n", stream.frame());
            id = registry.connections(audience).get(0).id();

            // when
            assertEquals(": heartbeat\n", stream.frame());
            assertEquals(": heartbeat\n", stream.frame());

            // then
            assertEquals(id, registry.connections(audience).get(0).id());
        }
        assertEquals(id, probe.awaitClose(id).id());
        assertTrue(registry.connections(audience).isEmpty());
        assertEquals(id, probe.opened.remove());
        assertTrue(probe.closed.isEmpty());
    }

    @Test
    @DisplayName("읽지 않는 HTTP 연결은 전송 마감으로 정리되고 다른 연결은 계속 받는다")
    void stream_timesOutSlowSocketAndKeepsOtherClient_bufferBackedUp() throws Exception {
        // given
        var audience = EventAudience.service();
        try (var slow = new Socket()) {
            slow.setReceiveBufferSize(1024);
            slow.setSoTimeout(3000);
            slow.connect(new InetSocketAddress("127.0.0.1", port));
            slow.getOutputStream().write(("GET /api/sse/public HTTP/1.1\r\n"
                    + "Host: localhost\r\nAccept: text/event-stream\r\nX-Probe: slow\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            readHeaders(slow);
            var slowConnection = registry.connections(audience).get(0);
            try (var healthy = connect(request("/api/sse/public"))) {
                assertEquals(": connected\n", healthy.frame());
                var frame = (": " + "x".repeat(12000) + "\n\n").getBytes(StandardCharsets.UTF_8);

                // when
                for (int i = 0; i < 400; i++) {
                    slowConnection.send(frame);
                }
                var closed = probe.awaitClose(slowConnection.id());
                publisher.publish(SseEventPublisherTest.stock(audience));

                // then
                assertEquals(SseConnectionRegistry.End.TIMEOUT, closed.reason());
                assertTrue(probe.slowCompleted.await(5, TimeUnit.SECONDS));
                assertEquals(1, registry.connections(audience).size());
                assertEquals(slowConnection.id(), probe.opened.remove());
                assertEquals("stock-trade", healthy.event().name());
            }
            var remaining = probe.opened.remove();
            assertEquals(remaining, probe.awaitClose(remaining).id());
        }
    }

    private void readHeaders(Socket socket) throws Exception {
        var input = new BufferedInputStream(socket.getInputStream());
        var headers = new StringBuilder();
        while (!headers.toString().endsWith("\r\n\r\n")) {
            int next = input.read();
            if (next < 0) {
                throw new EOFException("No SSE response");
            }
            headers.append((char) next);
        }
        assertTrue(headers.toString().startsWith("HTTP/1.1 200"));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeConfiguration {
        @Bean
        Probe probe() {
            return new Probe();
        }

        @Bean
        FilterRegistrationBean<Filter> sseCompletionProbe(Probe probe) {
            Filter filter = (request, response, chain) -> {
                chain.doFilter(request, response);
                if (request.isAsyncStarted() && "slow".equals(
                        ((HttpServletRequest) request).getHeader("X-Probe"))) {
                    request.getAsyncContext().addListener(new AsyncListener() {
                        @Override
                        public void onComplete(AsyncEvent event) {
                            probe.slowCompleted.countDown();
                        }

                        @Override
                        public void onTimeout(AsyncEvent event) {}

                        @Override
                        public void onError(AsyncEvent event) {}

                        @Override
                        public void onStartAsync(AsyncEvent event) {}
                    });
                }
            };
            var registration = new FilterRegistrationBean<>(filter);
            registration.addUrlPatterns("/api/sse/public");
            return registration;
        }
    }

    static final class Probe {
        final BlockingQueue<UUID> opened = new LinkedBlockingQueue<>();
        final BlockingQueue<SseConnectionRegistry.Closed> closed = new LinkedBlockingQueue<>();
        final CountDownLatch slowCompleted = new CountDownLatch(1);

        @EventListener
        void opened(SseConnectionRegistry.Opened event) {
            opened.add(event.id());
        }

        @EventListener
        void closed(SseConnectionRegistry.Closed event) {
            closed.add(event);
        }

        SseConnectionRegistry.Closed awaitClose(UUID id) throws InterruptedException {
            var event = closed.poll(6, TimeUnit.SECONDS);
            assertNotNull(event, "SSE connection was not released");
            assertEquals(id, event.id());
            return event;
        }
    }
}
