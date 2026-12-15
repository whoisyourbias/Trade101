package com.trade101.global.sse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.event.EventAudience;
import com.trade101.global.event.RealtimeEvent;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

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

    @ParameterizedTest
    @EnumSource(value = Interval.class, names = {"DAY", "WEEK", "MONTH"})
    @DisplayName("모든 날짜 주기의 초기 봉과 과거 봉은 같은 기준이며 실패 후 같은 구간을 재시도한다")
    void stream_deliversHistoryOnSameStream_longRangeSelected(Interval interval) throws Exception {
        // given
        fixture.now = Instant.parse("2026-12-14T05:00:00Z");
        var identity = new MemberSessionService.Identity(7, 1, "");
        try (var stream = connect(request("/api/sse/member?stockDetail=true").header("X-Detail-Test", "allowed"))) {
            UUID id = UUID.fromString(await(stream, "stock-detail-stream").data().get("streamEpoch").asString());
            selections.select(identity, new StockDetailSelectionRequest(id, 1, "005930", interval, 10)).join();
            var complete = await(stream, "stock-detail-chart-complete").data();
            var before = LocalDate.parse(complete.get("nextBefore").asString());

            // when
            fixture.failHistory = true;
            charts.history(identity, id, 1, complete.get("syncVersion").asLong(), before);
            assertThat(await(stream, "stock-detail-history-error").data().get("before").asString())
                    .isEqualTo(before.toString());
            fixture.failHistory = false;
            charts.history(identity, id, 1, complete.get("syncVersion").asLong(), before);

            // then
            var page = await(stream, "stock-detail-history-part").data();
            assertThat(LocalDate.parse(page.get("bars").get(0).get("endDate").asString())).isBefore(before);
            assertThat(page.get("bars").get(0).get("close").asInt()).isEqualTo(fixture.close);
            assertThat(await(stream, "stock-detail-history-complete").data().get("before").asString())
                    .isEqualTo(before.toString());
        }
        org.awaitility.Awaitility.await().until(() -> registry.currentMemberStream(7) == null);
    }

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.BEFORE_METHOD)
    @DisplayName("복구한 판의 날짜 커서가 같아도 이전 판의 과거 요청은 현재 조회를 진행시키지 않는다")
    void stream_rejectsPreviousSyncHistory_whenCursorUnchanged() throws Exception {
        var identity = new MemberSessionService.Identity(7, 1, "");
        fixture.now = Instant.parse("2026-12-14T05:00:00Z");
        try (var stream = connect(request("/api/sse/member?stockDetail=true").header("X-Detail-Test", "allowed"))) {
            UUID id = UUID.fromString(await(stream, "stock-detail-stream").data().get("streamEpoch").asString());
            selections.select(identity, new StockDetailSelectionRequest(id, 1, "005930", Interval.DAY, 10)).join();
            var original = await(stream, "stock-detail-chart-complete").data();
            var before = LocalDate.parse(original.get("nextBefore").asString());

            status(id, RealtimeStatusChanged.Status.RECOVERING);
            status(id, RealtimeStatusChanged.Status.READY);
            var replacement = await(stream, "stock-detail-chart-complete").data();
            assertThat(replacement.get("nextBefore").asString()).isEqualTo(before.toString());

            assertThatThrownBy(() -> charts.history(identity, id, 1, original.get("syncVersion").asLong(), before))
                    .isInstanceOfSatisfying(BusinessException.class, failure ->
                            assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.STOCK_DETAIL_SELECTION_CONFLICT));
            charts.history(identity, id, 1, replacement.get("syncVersion").asLong(), before);
            var complete = await(stream, "stock-detail-history-complete").data();
            assertThat(complete.get("before").asString()).isEqualTo(before.toString());
            assertThat(complete.get("syncVersion").asLong()).isEqualTo(replacement.get("syncVersion").asLong());
        }
        org.awaitility.Awaitility.await().until(() -> registry.currentMemberStream(7) == null);
    }

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.BEFORE_METHOD)
    @DisplayName("한국 날짜가 바뀌면 새 판의 스냅샷을 보내고 이전 판의 지연 이벤트를 버린다")
    void stream_restartsPresetBasis_atKoreanDateChange() throws Exception {
        // given
        var identity = new MemberSessionService.Identity(7, 1, "");
        fixture.now = Instant.parse("2026-12-14T14:59:59Z");
        try (var stream = connect(request("/api/sse/member?stockDetail=true").header("X-Detail-Test", "allowed"))) {
            UUID id = UUID.fromString(await(stream, "stock-detail-stream").data().get("streamEpoch").asString());
            selections.select(identity, new StockDetailSelectionRequest(id, 1, "005930", Interval.DAY, 1)).join();
            var original = fixture.sync;
            assertThat(await(stream, "stock-detail-chart-complete").data().get("syncVersion").asLong())
                    .isEqualTo(original.version());

            // when
            fixture.now = fixture.now.plusSeconds(1);
            invokeMethod(charts, "check");

            // then
            long replacement = await(stream, "stock-detail-sync").data().get("syncVersion").asLong();
            assertThat(replacement).isEqualTo(original.version() + 1);
            assertThat(await(stream, "stock-detail-quote").data().get("kind").asString()).isEqualTo("SNAPSHOT");
            var part = await(stream, "stock-detail-chart-part").data();
            assertThat(part.get("syncVersion").asLong()).isEqualTo(replacement);
            assertThat(part.get("bars").get(0).get("startDate").asString()).isEqualTo("2026-12-15");
            assertThat(await(stream, "stock-detail-chart-complete").data().get("syncVersion").asLong())
                    .isEqualTo(replacement);
            selections.send(original, "stock-detail-chart-upsert", Map.of());
            selections.send(fixture.sync, "stock-detail-test-probe", Map.of());
            assertThat(stream.event().name()).isEqualTo("stock-detail-test-probe");
        }
        org.awaitility.Awaitility.await().until(() -> registry.currentMemberStream(7) == null);
    }

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.BEFORE_METHOD)
    @DisplayName("동일 선택은 한 번 구독하고 늦은 삭제가 새 선택과 별도 구독에 영향을 주지 않는다")
    void select_keepsNewAndIndependentSubscriptions_duplicateSelectionAndStaleDelete() throws Exception {
        // given
        var identity = new MemberSessionService.Identity(7, 1, "");
        try (var stream = connect(request("/api/sse/member?stockDetail=true").header("X-Detail-Test", "allowed"))) {
            UUID id = UUID.fromString(await(stream, "stock-detail-stream").data().get("streamEpoch").asString());
            var owner = registry.currentMemberStream(7).owner();
            fixture.subscriptions.change(owner, "035420", true).toCompletableFuture().join();
            var request = new StockDetailSelectionRequest(id, 1, "005930", Interval.DAY, 1);
            var detailAccepted = new CompletableFuture<Void>();
            fixture.subscriptions.detailAccepted = detailAccepted;

            // when
            var first = selections.select(identity, request);
            var duplicate = selections.select(identity, request);
            assertThat(duplicate).isSameAs(first).isNotDone();
            detailAccepted.complete(null);
            duplicate.join();
            await(stream, "stock-detail-chart-complete");
            assertThat(selections.select(identity, request)).isSameAs(first);
            selections.send(fixture.sync, "stock-detail-test-probe", Map.of());
            assertThat(stream.event().name()).isEqualTo("stock-detail-test-probe");

            selections.select(identity, new StockDetailSelectionRequest(id, 2, "000660", Interval.DAY, 1)).join();
            selections.remove(identity, id, 1);

            // then
            var replacement = await(stream, "stock-detail-chart-complete").data();
            assertThat(replacement.get("selectionVersion").asLong()).isEqualTo(2);
            assertThat(replacement.get("stockCode").asString()).isEqualTo("000660");
            assertThat(selections.current(fixture.sync)).isTrue();
            assertThat(fixture.subscriptions.detailChanges)
                    .containsExactly("+005930", "+000660", "-005930");
            assertThat(fixture.subscriptions.explicitChanges).containsExactly("+035420");
            events.publishToMember(SseEventPublisherTest.order(EventAudience.member(7)), id);
            assertThat(stream.event().name()).isEqualTo("order-update");
        }
        org.awaitility.Awaitility.await().until(() -> registry.currentMemberStream(7) == null);
    }

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.BEFORE_METHOD)
    @DisplayName("1초봉은 실제 체결의 가격과 거래량을 REST 재조회 전에 회원 SSE로 보낸다")
    void stream_deliversSecondBarFromTrade_beforeRestRefresh() throws Exception {
        // given
        fixture.now = Instant.parse("2026-12-14T05:00:00Z");
        var identity = new MemberSessionService.Identity(7, 1, "");
        try (var stream = connect(request("/api/sse/member?stockDetail=true").header("X-Detail-Test", "allowed"))) {
            UUID id = UUID.fromString(await(stream, "stock-detail-stream").data().get("streamEpoch").asString());
            selections.select(identity, new StockDetailSelectionRequest(id, 1, "005930", Interval.SECOND, 1)).join();
            await(stream, "stock-detail-chart-complete");

            // when
            fixture.now = fixture.now.plusSeconds(1);
            var tick = new StockTradeReceived("005930", "005930", StockTradeReceived.Exchange.KRX,
                    LocalTime.parse("14:00:01"), BigDecimal.valueOf(65200), StockTradeReceived.PriceMovement.UP,
                    BigDecimal.valueOf(200), BigDecimal.ONE, 27L, null, 100L);
            events.publishToMember(RealtimeEvent.of(EventAudience.member(7), fixture.now, tick), id, false);
            invokeMethod(charts, "check");

            // then
            var live = await(stream, "stock-detail-chart-upsert").data().get("bar");
            assertThat(live.get("time").asString()).isEqualTo("2026-12-14T05:00:01Z");
            assertThat(live.get("close").asInt()).isEqualTo(65200);
            assertThat(live.get("volume").asLong()).isEqualTo(27L);
        }
        org.awaitility.Awaitility.await().until(() -> registry.currentMemberStream(7) == null);
    }

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.BEFORE_METHOD)
    @DisplayName("달력 범위의 종료일을 공급자 조회와 SSE에 적용하고 과거 범위를 장중에 재조회하지 않는다")
    void stream_usesCalendarDatesAndStopsOutsideExplicitRange_historicalSelection() throws Exception {
        // given
        fixture.now = Instant.parse("2026-12-14T05:00:00Z");
        var identity = new MemberSessionService.Identity(7, 1, "");
        var start = LocalDate.of(2026, 10, 1);
        var end = LocalDate.of(2026, 11, 13);
        try (var stream = connect(request("/api/sse/member?stockDetail=true").header("X-Detail-Test", "allowed"))) {
            UUID id = UUID.fromString(await(stream, "stock-detail-stream").data().get("streamEpoch").asString());

            // when / then
            assertThatThrownBy(() -> selections.select(identity,
                    new StockDetailSelectionRequest(id, 1, "005930", Interval.DAY, 1, end, start)))
                    .isInstanceOfSatisfying(BusinessException.class,
                            failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
            assertThatThrownBy(() -> selections.select(identity,
                    new StockDetailSelectionRequest(id, 1, "005930", Interval.DAY, 1, start, LocalDate.of(2026, 12, 15))))
                    .isInstanceOfSatisfying(BusinessException.class,
                            failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));

            selections.select(identity, new StockDetailSelectionRequest(id, 1, "005930", Interval.DAY, 1, start, end)).join();
            var part = await(stream, "stock-detail-chart-part").data();
            assertThat(part.get("startDate").asString()).isEqualTo(start.toString());
            assertThat(part.get("endDate").asString()).isEqualTo(end.toString());
            assertThat(part.get("bars").get(0).get("startDate").asString()).isEqualTo(end.toString());
            assertThat(await(stream, "stock-detail-chart-complete").data().has("nextBefore")).isFalse();

            int initialCalls = fixture.calls.get();
            fixture.now = fixture.now.plusSeconds(61);
            trade(id, 65300);
            invokeMethod(charts, "check");
            assertThat(fixture.calls.get()).isEqualTo(initialCalls);
        }
        org.awaitility.Awaitility.await().until(() -> registry.currentMemberStream(7) == null);
    }

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.BEFORE_METHOD)
    @DisplayName("선택·현재가·체결 감지 차트·무신호 보완의 HTTP 지연을 각각 측정한다")
    void stream_reportsSeparateLatencyDistributions_underControlledClock() throws Exception {
        fixture.now = Instant.parse("2026-12-14T01:00:00Z");
        var identity = new MemberSessionService.Identity(7, 1, "");
        var initial = new ArrayList<Long>();
        var quote = new ArrayList<Long>();
        var triggered = new ArrayList<Long>();
        var quiet = new ArrayList<Long>();

        try (var stream = connect(request("/api/sse/member?stockDetail=true").header("X-Detail-Test", "allowed"))) {
            UUID id = UUID.fromString(await(stream, "stock-detail-stream").data().get("streamEpoch").asString());
            for (int trial = 1; trial <= 20; trial++) {
                long started = System.nanoTime();
                selections.select(identity, new StockDetailSelectionRequest(id, trial, "005930", Interval.DAY, 1)).join();
                await(stream, "stock-detail-quote");
                await(stream, "stock-detail-chart-complete");
                initial.add(elapsedMillis(started));

                int price = 66000 + trial * 3;
                Instant tradeAt = fixture.now;
                started = System.nanoTime();
                trade(id, price);
                fixture.now = tradeAt.plusMillis(500);
                invokeMethod(quotes, "emit");
                assertThat(await(stream, "stock-detail-quote").data().get("currentPrice").asInt()).isEqualTo(price);
                quote.add(500L + elapsedMillis(started));

                fixture.close = price;
                int calls = fixture.calls.get();
                fixture.now = tradeAt.plusSeconds(15).minusMillis(1);
                invokeMethod(charts, "check");
                assertThat(fixture.calls.get()).isEqualTo(calls);
                fixture.now = tradeAt.plusSeconds(15);
                started = System.nanoTime();
                invokeMethod(charts, "check");
                assertThat(await(stream, "stock-detail-chart-upsert").data().get("bar").get("close").asInt())
                        .isEqualTo(price);
                triggered.add(15_000L + elapsedMillis(started));

                fixture.close = price + 1;
                calls = fixture.calls.get();
                fixture.now = tradeAt.plusSeconds(75).minusMillis(1);
                invokeMethod(charts, "check");
                assertThat(fixture.calls.get()).isEqualTo(calls);
                fixture.now = tradeAt.plusSeconds(75);
                started = System.nanoTime();
                invokeMethod(charts, "check");
                assertThat(await(stream, "stock-detail-chart-upsert").data().get("bar").get("close").asInt())
                        .isEqualTo(price + 1);
                quiet.add(60_000L + elapsedMillis(started));
            }
        }
        long initialP95 = p95(initial);
        long quoteP95 = p95(quote);
        long triggeredP95 = p95(triggered);
        long quietP95 = p95(quiet);
        System.out.printf("STOCK_DETAIL_HTTP_P95 samples=20 initial=%d quote=%d triggered=%d quiet=%d%n",
                initialP95, quoteP95, triggeredP95, quietP95);
        assertThat(initialP95).isLessThanOrEqualTo(10_000L);
        assertThat(quoteP95).isLessThanOrEqualTo(1_000L);
        assertThat(triggeredP95).isLessThanOrEqualTo(25_000L);
        assertThat(quietP95).isLessThanOrEqualTo(70_000L);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "TRADE101_STOCK_DETAIL_BROWSER", matches = "1")
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.BEFORE_METHOD)
    @DisplayName("Chrome에서 연속 종목 전환, 부분 실패 복구와 세 가지 차트 표시 지연을 검증한다")
    void stream_reachesBrowser_underControlledClock() throws Exception {
        fixture.now = Instant.parse("2026-12-14T01:00:00Z");
        var frontend = Path.of("../frontend").toAbsolutePath();
        Process browser = new ProcessBuilder("node", "scripts/stock-detail-convergence.mjs", Integer.toString(port))
                .directory(frontend.toFile()).inheritIO().start();
        try {
            assertThat(browser.waitFor(90, TimeUnit.SECONDS)).as("Chrome verification finished").isTrue();
            assertThat(browser.exitValue()).isZero();
        } finally {
            browser.destroyForcibly();
        }
    }

    @RestController
    @ConditionalOnProperty(name = "TRADE101_STOCK_DETAIL_BROWSER", havingValue = "1")
    static final class BrowserControls {
        private final MemberSessionService.Identity identity = new MemberSessionService.Identity(7, 1, "");
        private final StockDetailSelectionService selections;
        private final StockDetailChartService charts;
        private final Fixture fixture;
        private final SseEventPublisher events;
        private volatile Instant tradeAt;

        BrowserControls(StockDetailSelectionService selections, StockDetailChartService charts, Fixture fixture,
                SseEventPublisher events) {
            this.selections = selections;
            this.charts = charts;
            this.fixture = fixture;
            this.events = events;
        }

        @PutMapping("/test/stock-detail/selection")
        CompletionStage<Map<String, ?>> select(@RequestBody StockDetailSelectionRequest request) {
            return selections.select(identity, request)
                    .thenApply(ignored -> Map.of("success", true, "data", Map.of("selectionVersion", request.selectionVersion())));
        }

        @DeleteMapping("/test/stock-detail/selection")
        Map<String, ?> remove(@RequestBody BrowserDeletion request) {
            selections.remove(identity, request.streamEpoch(), request.selectionVersion());
            return Map.of("success", true, "data", Map.of("selectionVersion", request.selectionVersion()));
        }

        @PostMapping("/test/stock-detail/chart")
        Map<String, ?> chart(@RequestParam String step, @RequestParam int price) {
            if ("failure".equals(step)) {
                selections.send(fixture.sync, "stock-detail-state", Map.of("area", "CHART", "state", "TEMPORARY_FAILURE"));
            } else if ("triggered".equals(step)) {
                tradeAt = fixture.now;
                var request = fixture.sync.request();
                events.publishToMember(RealtimeEvent.of(EventAudience.member(7), fixture.now,
                        new StockTradeReceived(request.stockCode(), request.stockCode(), StockTradeReceived.Exchange.KRX,
                                LocalTime.NOON, BigDecimal.valueOf(price), StockTradeReceived.PriceMovement.UP,
                                BigDecimal.ONE, BigDecimal.ONE, 1L, null, 1L)), request.streamEpoch(), false);
                checkDueAt(tradeAt.plusSeconds(15), price);
            } else if ("quiet".equals(step)) {
                checkDueAt(tradeAt.plusSeconds(75), price);
            } else {
                fixture.close = price;
            }
            return Map.of("success", true);
        }

        private void checkDueAt(Instant due, int price) {
            fixture.close = price;
            int calls = fixture.calls.get();
            fixture.now = due.minusMillis(1);
            invokeMethod(charts, "check");
            assertThat(fixture.calls.get()).isEqualTo(calls);
            fixture.now = due;
            invokeMethod(charts, "check");
            assertThat(fixture.calls.get()).isEqualTo(calls + 1);
        }
    }

    record BrowserDeletion(UUID streamEpoch, long selectionVersion) {}

    private static long elapsedMillis(long started) {
        return Duration.ofNanos(System.nanoTime() - started).toMillis();
    }

    private static long p95(List<Long> samples) {
        var sorted = samples.stream().sorted().toList();
        return sorted.get((int) Math.ceil(sorted.size() * 0.95) - 1);
    }

    private Event await(Stream stream, String name) throws Exception {
        for (int index = 0; index < 12; index++) {
            Event next;
            try {
                next = stream.event();
            } catch (ExecutionException | TimeoutException failure) {
                throw new AssertionError("Failed while waiting for SSE " + name
                        + "; last open=" + fixture.lastOpened + "; last close=" + fixture.lastClosed, failure);
            }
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
            KrxTradingCalendar.class, StockDetailChartPublisher.class, StockDetailMetrics.class, BrowserControls.class})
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
        @Bean RealtimeSubscriptionGateway subscriptions(Fixture fixture) {
            return fixture.subscriptions;
        }
        @Bean MarketDataGateway market() {
            return (memberId, code) -> {
                boolean samsung = "005930".equals(code);
                return new StockBasicInfo(code, BigDecimal.valueOf(samsung ? 65000 : 95000),
                        MarketDataGateway.Direction.UP, samsung ? "삼성전자" : "SK하이닉스", BigDecimal.ZERO, BigDecimal.ZERO);
            };
        }
        @Bean StockChartGateway stockChart(Fixture fixture) {
            return new StockChartGateway() {
                @Override
                public List<Row> load(long memberId, String code, Interval interval, LocalDate from,
                        LocalDate to, java.util.function.BooleanSupplier current) {
                    return find(interval, to, to);
                }

                @Override
                public AdjustedPage adjustedPage(long memberId, String code, Interval interval, LocalDate base,
                        LocalDate from, LocalDate through, AdjustedPosition position,
                        java.util.function.BooleanSupplier current) {
                    if (fixture.failHistory && through.isBefore(base)) {
                        throw new IllegalStateException("test history unavailable");
                    }
                    var rows = find(interval, base, through);
                    return new AdjustedPage(rows, Optional.of(AdjustedPosition.start()));
                }

                private List<Row> find(Interval interval, LocalDate base, LocalDate through) {
                    fixture.calls.incrementAndGet();
                    int close = base.isBefore(LocalDate.of(2026, 12, 14)) ? fixture.close * 50 : fixture.close;
                    return List.of(new Row(through, BigDecimal.valueOf(64300), BigDecimal.valueOf(66000),
                            BigDecimal.valueOf(62000), BigDecimal.valueOf(close), fixture.close,
                            interval.intraday() ? through.atTime(14, 0) : null));
                }
            };
        }
    }

    static final class Fixture {
        volatile Instant now = Instant.parse("2026-12-14T06:00:00Z");
        volatile int close = 65000;
        volatile boolean failHistory;
        final AtomicInteger calls = new AtomicInteger();
        final SubscriptionProbe subscriptions = new SubscriptionProbe();
        volatile StockDetailSelectionService.Sync sync;
        volatile SseConnectionRegistry.Opened lastOpened;
        volatile SseConnectionRegistry.Closed lastClosed;

        @EventListener
        void opened(SseConnectionRegistry.Opened event) {
            lastOpened = event;
        }

        @EventListener
        void closed(SseConnectionRegistry.Closed event) {
            lastClosed = event;
        }

        @EventListener
        void capture(StockDetailSelectionService.Sync sync) {
            this.sync = sync;
        }
    }

    static final class SubscriptionProbe implements RealtimeSubscriptionGateway {
        final List<String> explicitChanges = new CopyOnWriteArrayList<>();
        final List<String> detailChanges = new CopyOnWriteArrayList<>();
        volatile CompletableFuture<Void> detailAccepted = CompletableFuture.completedFuture(null);

        @Override
        public CompletionStage<Void> change(SseMemberIdentity.Owner owner, String code, boolean subscribe,
                RequestLifetime lifetime) {
            explicitChanges.add((subscribe ? "+" : "-") + code);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletionStage<Void> changeDetail(SseMemberIdentity.Owner owner, String code, boolean subscribe) {
            detailChanges.add((subscribe ? "+" : "-") + code);
            return detailAccepted;
        }
    }
}
