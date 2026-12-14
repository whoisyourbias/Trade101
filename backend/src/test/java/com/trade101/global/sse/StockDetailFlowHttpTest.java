package com.trade101.global.sse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.util.ReflectionTestUtils.invokeMethod;

import com.trade101.domain.member.repository.MemberKiwoomConnectionRepository;
import com.trade101.domain.member.repository.MemberRepository;
import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.stock.dto.StockDetailSelectionRequest;
import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.domain.stock.gateway.MarketDataGateway;
import com.trade101.domain.stock.gateway.MarketDataGateway.StockBasicInfo;
import com.trade101.domain.stock.gateway.RealtimeStatusChanged;
import com.trade101.domain.stock.gateway.RealtimeSubscriptionGateway;
import com.trade101.domain.stock.gateway.StockChartGateway;
import com.trade101.domain.stock.gateway.StockTradeReceived;
import com.trade101.domain.stock.service.KrxTradingCalendar;
import com.trade101.domain.stock.service.StockDetailChartService;
import com.trade101.domain.stock.service.StockDetailChartPublisher;
import com.trade101.domain.stock.service.StockDetailMetrics;
import com.trade101.domain.stock.service.StockDetailQuoteService;
import com.trade101.domain.stock.service.StockDetailSelectionService;
import com.trade101.global.event.EventAudience;
import com.trade101.global.event.RealtimeEvent;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

@SpringBootTest(classes = {SseHttpTestSupport.App.class, StockDetailFlowHttpTest.Config.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "trade101.sse.heartbeat-interval=100ms")
class StockDetailFlowHttpTest extends SseHttpTestSupport {
    @Autowired StockDetailSelectionService selections;
    @Autowired StockDetailQuoteService quotes;
    @Autowired StockDetailChartService charts;
    @Autowired SseEventPublisher events;
    @Autowired SseConnectionRegistry registry;
    @Autowired Fixture fixture;

    @Test
    @DisplayName("회원 SSE로 시세와 차트를 받고 키움 및 브라우저 재연결과 마감 60초 뒤 최종 봉을 확인한다")
    void stream_deliversSnapshotsUpdatesAndRecovery_memberDetail() throws Exception {
        // given
        var identity = new MemberSessionService.Identity(7, 1, "");
        Instant close = Instant.parse("2026-12-14T06:30:00Z");
        fixture.now = close.minusSeconds(120);
        try (var stream = connect(request("/api/sse/member?stockDetail=true").header("X-Detail-Test", "allowed"))) {
            UUID id = UUID.fromString(await(stream, "stock-detail-stream").data().get("streamEpoch").asString());
            selections.select(identity, new StockDetailSelectionRequest(id, 1, "005930", Interval.DAY, 1)).join();
            assertThat(await(stream, "stock-detail-quote").data().get("currentPrice").asInt()).isEqualTo(65000);
            assertThat(await(stream, "stock-detail-chart-part").data().get("bars").size()).isEqualTo(1);
            await(stream, "stock-detail-chart-complete");

            // when
            fixture.now = fixture.now.plusMillis(100);
            trade(id, 65100);
            fixture.now = fixture.now.plusMillis(100);
            trade(id, 65200);
            invokeMethod(quotes, "emit");
            fixture.now = fixture.now.plusMillis(100);
            trade(id, 65300);
            fixture.now = fixture.now.plusMillis(200);
            invokeMethod(quotes, "emit");

            // then
            var quote = stream.event();
            assertThat(quote.name()).isEqualTo("stock-detail-quote");
            assertThat(quote.data().get("currentPrice").asInt()).isEqualTo(65300);

            // when
            fixture.now = close;
            invokeMethod(charts, "check");
            assertThat(await(stream, "stock-detail-chart-upsert").data().get("bar").get("status").asString())
                    .isEqualTo("FINAL");
            int atClose = fixture.calls.get();
            fixture.now = close.plusSeconds(59);
            fixture.close = 65400;
            invokeMethod(charts, "check");
            assertThat(fixture.calls.get()).isEqualTo(atClose);
            fixture.now = close.plusSeconds(60);
            invokeMethod(charts, "check");

            // then
            var finalBar = await(stream, "stock-detail-chart-upsert").data().get("bar");
            assertThat(finalBar.get("close").asInt()).isEqualTo(65400);
            assertThat(finalBar.get("volume").asLong()).isEqualTo(65400);
            fixture.now = close.plusSeconds(180);
            invokeMethod(charts, "check");
            assertThat(fixture.calls.get()).isEqualTo(atClose + 1);

            // when / then
            status(id, RealtimeStatusChanged.Status.RECOVERING);
            status(id, RealtimeStatusChanged.Status.READY);
            assertThat(await(stream, "stock-detail-sync").data().get("syncVersion").asLong()).isEqualTo(3);
            assertThat(await(stream, "stock-detail-quote").data().get("kind").asString()).isEqualTo("SNAPSHOT");
            await(stream, "stock-detail-chart-complete");
        }
        org.awaitility.Awaitility.await().until(() -> registry.currentMemberStream(7) == null);

        // when
        try (var replacement = connect(request("/api/sse/member?stockDetail=true").header("X-Detail-Test", "allowed"))) {
            UUID id = UUID.fromString(await(replacement, "stock-detail-stream").data().get("streamEpoch").asString());
            selections.select(identity, new StockDetailSelectionRequest(id, 1, "005930", Interval.DAY, 1)).join();

            // then
            assertThat(await(replacement, "stock-detail-quote").data().get("streamEpoch").asString()).isEqualTo(id.toString());
            assertThat(await(replacement, "stock-detail-chart-part").data().get("bars").get(0).get("close").asInt())
                    .isEqualTo(65400);
            await(replacement, "stock-detail-chart-complete");
        }
    }

    private Event await(Stream stream, String name) throws Exception {
        for (int index = 0; index < 12; index++) {
            Event next = stream.event();
            if (name.equals(next.name())) {
                return next;
            }
        }
        throw new AssertionError("Missing SSE " + name);
    }

    private void trade(UUID stream, int price) {
        events.publishToMember(RealtimeEvent.of(EventAudience.member(7), fixture.now,
                new StockTradeReceived("005930", "005930", StockTradeReceived.Exchange.KRX,
                        java.time.LocalTime.NOON, BigDecimal.valueOf(price), StockTradeReceived.PriceMovement.UP,
                        BigDecimal.valueOf(100), BigDecimal.ONE, 1L, null, 1L)), stream, false);
    }

    private void status(UUID stream, RealtimeStatusChanged.Status status) {
        events.publishToMember(RealtimeEvent.of(EventAudience.member(7), fixture.now, new RealtimeStatusChanged(status)), stream);
    }

    @TestConfiguration(proxyBeanMethods = false)
    @Import({StockDetailSelectionService.class, StockDetailQuoteService.class, StockDetailChartService.class,
            KrxTradingCalendar.class, StockDetailChartPublisher.class, StockDetailMetrics.class})
    static class Config {
        @Bean Fixture fixture() { return new Fixture(); }
        @Bean Executor stockDetailExecutor() { return Runnable::run; }
        @Bean Clock clock(Fixture fixture) {
            return new Clock() {
                @Override public ZoneId getZone() { return ZoneOffset.UTC; }
                @Override public Clock withZone(ZoneId zone) { return Clock.fixed(fixture.now, zone); }
                @Override public Instant instant() { return fixture.now; }
            };
        }
        @Bean SseMemberIdentity sseIdentity() {
            return request -> "allowed".equals(request.getHeader("X-Detail-Test"))
                    ? OptionalLong.of(7) : OptionalLong.empty();
        }
        @Bean MemberSessionService sessions() {
            var sessions = mock(MemberSessionService.class);
            when(sessions.isCurrent(org.mockito.ArgumentMatchers.any())).thenReturn(true);
            return sessions;
        }
        @Bean MemberRepository members() {
            var members = mock(MemberRepository.class);
            when(members.connectionVersion(7)).thenReturn(Optional.of(4L));
            return members;
        }
        @Bean MemberKiwoomConnectionRepository credentials() {
            var credentials = mock(MemberKiwoomConnectionRepository.class);
            when(credentials.existsById(7L)).thenReturn(true);
            return credentials;
        }
        @Bean RealtimeSubscriptionGateway subscriptions() {
            return (owner, code, subscribe, lifetime) -> CompletableFuture.completedFuture(null);
        }
        @Bean MarketDataGateway market() {
            return (memberId, code) -> new StockBasicInfo(code, BigDecimal.valueOf(65000),
                    MarketDataGateway.Direction.UP, "삼성전자", BigDecimal.ZERO, BigDecimal.ZERO);
        }
        @Bean StockChartGateway stockChart(Fixture fixture) {
            return (memberId, code, interval, from, to, current) -> {
                fixture.calls.incrementAndGet();
                return List.of(new StockChartGateway.Row(LocalDate.of(2026, 12, 14), BigDecimal.valueOf(64300),
                        BigDecimal.valueOf(66000), BigDecimal.valueOf(62000), BigDecimal.valueOf(fixture.close), fixture.close));
            };
        }
    }

    static final class Fixture {
        volatile Instant now = Instant.parse("2026-12-14T06:00:00Z");
        volatile int close = 65000;
        final AtomicInteger calls = new AtomicInteger();
    }
}
