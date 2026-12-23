package com.trade101.global.sse;

import com.trade101.domain.stock.gateway.StockTradeReceived;
import com.trade101.domain.stock.service.MarketSessionService;
import com.trade101.global.event.RealtimeEvent;
import com.trade101.infra.kiwoom.config.MarketCalendarProperties;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

@org.junit.jupiter.api.TestMethodOrder(org.junit.jupiter.api.MethodOrderer.OrderAnnotation.class)
@ActiveProfiles("verification")
@SpringBootTest(classes = {SseHttpTestSupport.App.class, RealtimeSseTestSupport.RealtimeApp.class,
        MarketCalendarProperties.class, MarketSessionService.class, HomeRealtimeHttpTest.SlowReader.class},
        properties = "trade101.sse.max-pending-frames=1", webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class HomeRealtimeHttpTest extends RealtimeSseTestSupport {
    @Autowired SlowReader reader;
    @MockitoSpyBean SseEventPublisher publisher;

    // 클라이언트가 flush된 값을 읽어도 서버는 아직 전송 중인 프레임을 큐에서 빼지 않았을 수 있다.
    static class StreamWrites {
        private volatile FutureTask<Void> latest;

        HttpServletRequest track(HttpServletRequest request) {
            return new HttpServletRequestWrapper(request) {
                @Override
                public AsyncContext startAsync() {
                    var delegate = super.startAsync();
                    var context = mock(AsyncContext.class, delegatesTo(delegate));
                    doAnswer(call -> {
                        Runnable drain = call.getArgument(0);
                        var task = new FutureTask<Void>(drain, null);
                        latest = task;
                        delegate.start(task);
                        return null;
                    }).when(context).start(any());
                    return context;
                }
            };
        }

        void awaitDrain() throws Exception {
            var task = latest;
            assertNotNull(task, "수신한 프레임의 전송 작업이 등록되지 않았습니다.");
            task.get(4, TimeUnit.SECONDS);
        }
    }

    // 지정한 HTTP 응답의 첫 체결 쓰기만 보류한다. 공용 작업자와 다른 응답은 계속 진행한다.
    static class SlowReader implements Filter {
        final Gate gate = new Gate();
        final StreamWrites first = new StreamWrites();
        final StreamWrites slow = new StreamWrites();

        @Override
        public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
                throws IOException, ServletException {
            var http = (HttpServletRequest) request;
            if (http.getHeader("X-Test-First") != null) {
                chain.doFilter(first.track(http), response);
                return;
            }
            if (http.getHeader("X-Test-Slow") == null) {
                chain.doFilter(request, response);
                return;
            }
            var delegate = response.getOutputStream();
            var stream = new ServletOutputStream() {
                @Override public boolean isReady() { return delegate.isReady(); }
                @Override public void setWriteListener(WriteListener listener) { delegate.setWriteListener(listener); }
                @Override public void flush() throws IOException { delegate.flush(); }
                @Override public void write(int value) throws IOException { delegate.write(value); }
                @Override public void write(byte[] bytes, int offset, int length) throws IOException {
                    if (new String(bytes, offset, length, StandardCharsets.UTF_8).contains("event: stock-trade")) {
                        gate.pause("trade");
                    }
                    delegate.write(bytes, offset, length);
                }
            };
            chain.doFilter(slow.track(http), new HttpServletResponseWrapper((HttpServletResponse) response) {
                @Override public ServletOutputStream getOutputStream() { return stream; }
            });
        }
    }

    @Test
    @org.junit.jupiter.api.Order(1)
    @org.springframework.test.annotation.DirtiesContext
    @DisplayName("한 프레임 대기열의 초기 순서를 지키고 재연결 때 장운영 등록만 거절돼도 시세를 전달한다")
    void stream_sendsQuoteThenStates_smallQueue() throws Exception {
        // given
        var published = trackTradePublication(22002);
        brokers.service.next();
        assertEquals("0B", brokers.service.next().at("/data/0/type/0").asText());
        assertEquals("0s", brokers.service.next().at("/data/0/type/0").asText());
        try (var first = connect(request("/api/sse/public").header("X-Test-First", "1"))) {
            assertTrue(first.frame().startsWith(": connected"));
            assertEquals("market-status", first.event().name());
            assertEquals("READY", first.event().data().path("status").asText());
            assertEquals("subscription-delay", first.event().name());
            brokers.service.send(fixture("0B"));
            var trade = first.event();
            reader.first.awaitDrain();

            // when
            try (var gate = reader.gate.hold("trade");
                    var next = connect(request("/api/sse/public").header("X-Test-Slow", "1"))) {
                assertTrue(next.frame().startsWith(": connected"));
                gate.awaitEntered();
                for (int price : new int[]{22001, 22002}) {
                    brokers.service.send(fixture("0B").replace("-20800", Integer.toString(price)));
                    assertEquals(price, first.event().data().path("currentPrice").asInt());
                    reader.first.awaitDrain();
                }
                // 첫 연결이 수신한 순간에는 느린 연결의 초기 대기열에 아직 이전 가격이 남아 있을 수 있다.
                assertTrue(published.await(4, TimeUnit.SECONDS), "두 연결에 22002 시세 발행이 완료되지 않았습니다.");
                gate.close();

                // then
                assertEquals(trade.data(), next.event().data());
                assertEquals("market-status", next.event().name());
                assertEquals("READY", next.event().data().path("status").asText());
                assertEquals("subscription-delay", next.event().name());
                assertEquals(22002, next.event().data().path("currentPrice").asInt());
                reader.slow.awaitDrain();
                brokers.service.send(fixture("0B").replace("-20800", "22003"));
                var last = next.event();
                assertEquals(22003, last.data().path("currentPrice").asInt());
                reader.slow.awaitDrain();
                brokers.service.send("{\"trnm\":\"REAL\",\"data\":[{\"type\":\"0s\",\"item\":\"\",\"values\":{\"215\":\"4\"}}]}");
                assertEquals("CLOSED", next.event().data().path("status").asText());
                reader.slow.awaitDrain();
                for (String signal : new String[]{"0", "3"}) {
                    brokers.service.send("""
                            {"trnm":"REAL","data":[{"type":"0s","item":"","values":{"215":"%s"}}]}
                            """.formatted(signal));
                }
                assertEquals("OPEN", next.event().data().path("status").asText());
                assertStored(com.trade101.global.event.EventAudience.service(), last);
            }
        }
        // 다음 연결의 0B 응답을 보류해 그 뒤의 0s만 거절한다.
        var peer = brokers.service;
        try (var gate = peer.commandGate.hold("0B")) {
            peer.disconnect();
            assertEquals("LOGIN", peer.next().path("trnm").asText());
            assertEquals("0B", peer.next().at("/data/0/type/0").asText());
            gate.awaitEntered();
            peer.rejectNextRequest();
        }
        assertEquals("0s", peer.next().at("/data/0/type/0").asText());
        try (var restored = connect(request("/api/sse/public"))) {
            assertTrue(restored.frame().startsWith(": connected"));
            assertEquals("stock-trade", restored.event().name());
            assertEquals("UNKNOWN", restored.event().data().path("status").asText());
            assertEquals("READY", restored.event().data().path("status").asText());
            assertEquals("subscription-delay", restored.event().name());
            peer.send(fixture("0B"));
            assertEquals("stock-trade", restored.event().name());
        }
    }

    private CountDownLatch trackTradePublication(int price) {
        var published = new CountDownLatch(1);
        doAnswer(call -> {
            RealtimeEvent event = call.getArgument(0);
            call.callRealMethod();
            if (event.data() instanceof StockTradeReceived trade
                    && SYMBOL.equals(trade.subscriptionCode())
                    && trade.currentPrice().intValueExact() == price) {
                published.countDown();
            }
            return null;
        }).when(publisher).publishLive(any());
        return published;
    }

    @Test
    @org.junit.jupiter.api.Order(2)
    @DisplayName("새 애플리케이션에서 체결 수신 전 보관값과 재생 프레임이 없다")
    void stream_startsEmpty_afterRestart() throws Exception {
        // given
        brokers.service.next();
        brokers.service.next();
        brokers.service.next();

        // when
        try (var stream = connect(request("/api/sse/public"))) {
            // then
            assertTrue(quotes.find(com.trade101.global.event.EventAudience.service(), SYMBOL).isEmpty());
            assertEquals("market-status", stream.event().name());
        }
    }

    @Test
    @DisplayName("초기 전송 중 변동을 병합하고 완료 후에는 일반 전달로 전환한다")
    void poll_keepsOnlyLatestPerSymbol_initializing() {
        // given
        var pending = new PublicSnapshot();
        byte[] first = {1};
        byte[] last = {2};
        pending.add(first);
        pending.finish();

        // when
        pending.merge("005930", first);
        pending.merge("005930", last);

        // then
        assertSame(first, pending.poll());
        assertSame(last, pending.poll());
        assertNull(pending.poll());
        assertFalse(pending.merge("005930", first));
    }
}
