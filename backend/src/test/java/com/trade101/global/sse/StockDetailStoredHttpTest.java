package com.trade101.global.sse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.util.ReflectionTestUtils.invokeMethod;

import com.trade101.domain.member.repository.MemberRepository;
import com.trade101.domain.stock.controller.StockHistoryHttpTestConfiguration;
import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.domain.stock.entity.StockChartBar;
import com.trade101.domain.stock.entity.StockChartCoverage;
import com.trade101.domain.stock.entity.StockChartSeries;
import com.trade101.domain.stock.gateway.StockTradeReceived;
import com.trade101.domain.stock.repository.StockChartHistoryRepository;
import com.trade101.domain.stock.service.StockHistoryTestConfiguration;
import java.net.http.HttpRequest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(classes = {SseHttpTestSupport.App.class, StockDetailFlowHttpTest.Config.class,
        StockHistoryTestConfiguration.class, StockHistoryHttpTestConfiguration.class, StockDetailStoredHttpTest.FixtureConfig.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "trade101.sse.heartbeat-interval=100ms")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class StockDetailStoredHttpTest extends SseHttpTestSupport {
    private static final String SOURCE = "https://mockapi.kiwoom.com";
    private static final String CODE = "005930";

    @Autowired StockChartHistoryRepository repository;
    @Autowired MemberRepository members;
    @Autowired StockDetailFlowHttpTest.Fixture clock;
    @Autowired StockDetailHistoryFixtures provider;
    @Autowired ReplayExecutor replayExecutor;
    @Autowired JdbcTemplate historyJdbc;

    @Test
    @DisplayName("회원이 장중에 처음 열어도 공용 수집으로 확정한 1초봉은 원천 재조회 없이 발행한다")
    void chart_readsCollectedSeconds_whenMemberSelectsForFirstTime() throws Exception {
        // given
        var now = StockDetailHistoryFixtures.NOW.truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        clock.now = now;
        var wall = java.time.Clock.fixed(now, java.time.ZoneOffset.UTC);
        var calendar = new com.trade101.domain.stock.service.KrxTradingCalendar(new JsonMapper());
        var type = Class.forName("com.trade101.domain.stock.service.StockChartCollectionService");
        var constructor = type.getDeclaredConstructor(StockChartHistoryRepository.class,
                com.trade101.domain.stock.service.KrxTradingCalendar.class, java.time.Clock.class, String.class, boolean.class);
        constructor.setAccessible(true);
        var collector = constructor.newInstance(repository, calendar, wall, SOURCE, true);
        var epoch = java.util.UUID.randomUUID();
        var events = java.util.Set.of(CODE);
        invokeMethod(collector, "subscription", new com.trade101.domain.stock.gateway.StockChartCollectionEvents.Subscription(
                epoch, events, events, now.minusSeconds(2)));
        for (int index = 0; index < 3; index++) {
            var at = now.minusSeconds(2 - index);
            var price = java.math.BigDecimal.valueOf(65_000 + index);
            var trade = new StockTradeReceived(CODE, CODE, StockTradeReceived.Exchange.KRX,
                    at.atZone(StockDetailHistoryFixtures.KST).toLocalTime(), price,
                    StockTradeReceived.PriceMovement.FLAT, null, null, 1L, null, (long) index + 10);
            invokeMethod(collector, "trade",
                    new com.trade101.domain.stock.gateway.StockChartCollectionEvents.Trade(epoch, trade, at));
        }
        invokeMethod(collector, "drain");
        int calls = provider.calls().size();

        // when
        try (var stream = connect(request("/api/sse/member?stockDetail=true").header("X-Detail-Test", "allowed"))) {
            var streamEpoch = event(stream, "stock-detail-stream").data().get("streamEpoch").asString();
            var selection = """
                    {"streamEpoch":"%s","selectionVersion":1,"stockCode":"005930","interval":"SECOND","rangeMonths":1}
                    """.formatted(streamEpoch);
            assertThat(rejected(json("/api/stocks/detail-subscription", "PUT", selection)).statusCode()).isEqualTo(202);
            var complete = event(stream, "stock-detail-chart-complete").data();

            // then
            assertThat(complete.get("barCount").asInt()).isEqualTo(1);
            assertThat(provider.calls()).hasSize(calls);
            var key = StockChartSeries.domestic(SOURCE, CODE, Interval.SECOND, null);
            assertThat(repository.window(key, now.minusSeconds(2), now, 2).rows()).singleElement()
                    .satisfies(row -> {
                        assertThat(row.start()).isEqualTo(now.minusSeconds(1));
                        assertThat(row.close()).isEqualByComparingTo("65001");
                        assertThat(row.volume()).isEqualTo(1);
                    });
        }
    }

    @Test
    @DisplayName("저장된 과거 186봉을 즉시 보내고 추가 저장 뒤에도 같은 페이지를 다시 보낸다")
    void history_deliversAvailableSuffix_andReplaysOriginalBounds() throws Exception {
        // given
        clock.now = StockDetailHistoryFixtures.NOW;
        var key = StockChartSeries.domestic(SOURCE, CODE, Interval.SECOND, null);
        var through = clock.now.truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var start = through.minusSeconds(378);
        saveSeconds(key, start, through);
        int calls = provider.calls().size();

        try (var stream = connect(request("/api/sse/member?stockDetail=true").header("X-Detail-Test", "allowed"))) {
            var epoch = event(stream, "stock-detail-stream").data().get("streamEpoch").asString();
            var selection = """
                    {"streamEpoch":"%s","selectionVersion":1,"stockCode":"005930","interval":"SECOND","rangeMonths":1}
                    """.formatted(epoch);
            assertThat(rejected(json("/api/stocks/detail-subscription", "PUT", selection)).statusCode()).isEqualTo(202);
            long version = event(stream, "stock-detail-sync").data().get("syncVersion").asLong();
            var initial = event(stream, "stock-detail-chart-complete").data();
            var cursor = initial.get("nextBeforeTime").asString();
            var request = """
                    {"streamEpoch":"%s","selectionVersion":1,"syncVersion":%s,"beforeTime":"%s"}
                    """.formatted(epoch, version, cursor);

            // when
            var invalid = selection.replace("\"selectionVersion\":1", "\"selectionVersion\":2");
            for (var body : List.of(invalid.replace("SECOND", "LIVE"),
                    invalid.replace("\"SECOND\"", "null"), invalid.replace("\"interval\":\"SECOND\",", ""))) {
                var rejected = rejected(json("/api/stocks/detail-subscription", "PUT", body));
                assertThat(rejected.statusCode()).isEqualTo(400);
                assertThat(new JsonMapper().readTree(rejected.body()).path("error").path("code").asText())
                        .isEqualTo("INVALID_INPUT");
            }
            assertThat(history(request)).isEqualTo(202);
            var page = event(stream, "stock-detail-history-complete").data();
            var outsider = rejected(json("/api/stocks/detail-subscription/history", "POST", request)
                    .setHeader("X-Detail-Test", "other-member"));
            assertThat(outsider.statusCode()).isEqualTo(409);
            assertThat(page.get("barCount").asInt()).isEqualTo(186);
            assertThat(page.get("nextBeforeTime").asString()).isEqualTo(start.toString());
            saveSeconds(key, start.minusSeconds(6), start);
            assertThat(history(request)).isEqualTo(202);
            var replay = event(stream, "stock-detail-history-complete").data();

            // then
            assertThat(replay.get("barCount").asInt()).isEqualTo(186);
            assertThat(replay.get("nextBeforeTime")).isEqualTo(page.get("nextBeforeTime"));
            assertThat(replay.get("snapshotId")).isNotEqualTo(page.get("snapshotId"));
            assertThat(history(request.replace(cursor, start.toString()))).isEqualTo(202);
            var next = event(stream, "stock-detail-history-complete").data();
            assertThat(next.get("barCount").asInt()).isEqualTo(6);
            assertThat(next.get("nextBeforeTime").asString()).isEqualTo(start.minusSeconds(6).toString());
            assertThat(provider.calls()).hasSize(calls);
            var outsideUpdateReplay = replayExecutor.pauseNext();
            var inFlight = rejected(json("/api/stocks/detail-subscription/history", "POST", request));
            var merged = rejected(json("/api/stocks/detail-subscription/history", "POST", request));
            assertThat(inFlight.statusCode()).isEqualTo(202);
            assertThat(merged.statusCode()).isEqualTo(202);
            var acceptedId = inFlight.headers().firstValue("X-Chart-Request-Id").orElseThrow();
            assertThat(merged.headers().firstValue("X-Chart-Request-Id").orElseThrow()).isNotEqualTo(acceptedId);
            assertThat(new JsonMapper().readTree(merged.body()).path("data").path("resultTraceId").asText()).isEqualTo(acceptedId);
            saveSeconds(key, start.minusSeconds(7), start.minusSeconds(6));
            outsideUpdateReplay.get(5, TimeUnit.SECONDS).run();
            var unaffected = event(stream, "stock-detail-history-complete").data();
            assertThat(unaffected.get("nextBeforeTime")).isEqualTo(page.get("nextBeforeTime"));
            assertThat(unaffected.get("traceId").asString()).isEqualTo(acceptedId);
            var queuedReplay = replayExecutor.pauseNext();
            var accepted = rejected(json("/api/stocks/detail-subscription/history", "POST", request));
            assertThat(accepted.statusCode()).isEqualTo(202);
            var traceId = accepted.headers().firstValue("X-Chart-Request-Id").orElseThrow();
            var correctedPrice = java.math.BigDecimal.valueOf(66_000);
            repository.save(key, List.of(new StockChartBar(start, correctedPrice, correctedPrice, correctedPrice,
                    correctedPrice, 1, clock.now)), null);
            queuedReplay.get(5, TimeUnit.SECONDS).run();
            var failure = event(stream, "stock-detail-history-error").data();
            assertThat(failure.get("reason").asString()).isEqualTo("PAGE_INVALIDATED");
            assertThat(failure.get("traceId").asString()).isEqualTo(traceId);
            var rejectedReplay = rejected(json("/api/stocks/detail-subscription/history", "POST", request));
            assertThat(rejectedReplay.statusCode()).isEqualTo(409);
            assertThat(rejectedReplay.headers().firstValue("X-Chart-Request-Id"))
                    .hasValueSatisfying(id -> assertThat(id).startsWith("chart-").isNotEqualTo(traceId));

            var nextRequest = request.replace(cursor, start.toString());
            var generationReplay = replayExecutor.pauseNext();
            assertThat(history(nextRequest)).isEqualTo(202);
            replaceSecondGeneration();
            generationReplay.get(5, TimeUnit.SECONDS).run();
            assertThat(event(stream, "stock-detail-history-error").data().get("reason").asString())
                    .isEqualTo("PAGE_INVALIDATED");
            assertThat(history(nextRequest)).isEqualTo(409);
            var replacement = selection.replace("\"selectionVersion\":1", "\"selectionVersion\":2");
            assertThat(rejected(json("/api/stocks/detail-subscription", "PUT", replacement)).statusCode()).isEqualTo(202);
            assertThat(event(stream, "stock-detail-sync").data().path("selectionVersion").asInt()).isEqualTo(2);
        }
    }

    @ParameterizedTest
    @EnumSource(value = Interval.class, names = {"SECOND", "DAY"})
    @DisplayName("0봉으로 완료한 날짜·시간 페이지도 같은 위치에서 재전달한다")
    void history_replaysEmptyPage_whenCoverageContainsNoTrades(Interval interval) throws Exception {
        // given
        clock.now = StockDetailHistoryFixtures.NOW;
        var zone = StockDetailHistoryFixtures.KST;
        var today = clock.now.atZone(zone).toLocalDate();
        if (interval == Interval.SECOND) {
            var key = StockChartSeries.domestic(SOURCE, CODE, interval, null);
            var first = clock.now.minusSeconds(192);
            saveSeconds(key, first, clock.now);
            repository.save(key, List.of(), new StockChartCoverage(utc(StockDetailHistoryFixtures.FROM),
                    first, StockChartCoverage.Kind.NO_TRADE, clock.now));
        } else {
            var key = StockChartSeries.domestic(SOURCE, CODE, interval, today);
            repository.save(key, List.of(), new StockChartCoverage(today.minusMonths(24).atStartOfDay(zone).toInstant(),
                    today.plusDays(1).atStartOfDay(zone).toInstant(), StockChartCoverage.Kind.NO_TRADE, clock.now));
            for (var date : List.of(today.minusDays(1), today.minusMonths(15))) {
                saveBars(key, date.atStartOfDay(zone).toInstant(), date.plusDays(1).atStartOfDay(zone).toInstant(), 86_400);
            }
        }

        var cursorKey = interval == Interval.SECOND ? "beforeTime" : "before";
        var nextKey = interval == Interval.SECOND ? "nextBeforeTime" : "nextBefore";
        try (var stream = connect(request("/api/sse/member?stockDetail=true").header("X-Detail-Test", "allowed"))) {
            var epoch = event(stream, "stock-detail-stream").data().get("streamEpoch").asString();
            var selection = """
                    {"streamEpoch":"%s","selectionVersion":1,"stockCode":"005930","interval":"%s","rangeMonths":24}
                    """.formatted(epoch, interval);
            assertThat(rejected(json("/api/stocks/detail-subscription", "PUT", selection)).statusCode()).isEqualTo(202);
            long sync = event(stream, "stock-detail-sync").data().get("syncVersion").asLong();
            var chart = event(stream, "stock-detail-chart-complete").data();
            var body = """
                    {"streamEpoch":"%s","selectionVersion":1,"syncVersion":%s,"%s":"%s"}
                    """.formatted(epoch, sync, cursorKey, chart.get(nextKey).asString());

            // when
            assertThat(history(body)).isEqualTo(202);
            var first = event(stream, "stock-detail-history-complete").data();
            assertThat(history(body)).isEqualTo(202);
            var replay = event(stream, "stock-detail-history-complete").data();

            // then
            assertThat(first.get("barCount").asInt()).isZero();
            assertThat(replay.get("barCount").asInt()).isZero();
            assertThat(replay.get("partCount").asInt()).isZero();
            assertThat(replay.get(cursorKey)).isEqualTo(first.get(cursorKey));
            assertThat(replay.get(nextKey)).isEqualTo(first.get(nextKey));
            assertThat(replay.get("endReason")).isEqualTo(first.get("endReason"));
            assertThat(replay.get("snapshotId")).isNotEqualTo(first.get("snapshotId"));

            var before = chart.get(nextKey).asString();
            if (interval == Interval.SECOND) {
                var upper = Instant.parse(before);
                saveSeconds(StockChartSeries.domestic(SOURCE, CODE, interval, null), upper.minusSeconds(1), upper);
            } else {
                var upper = java.time.LocalDate.parse(before).atStartOfDay(zone).toInstant();
                saveBars(StockChartSeries.domestic(SOURCE, CODE, interval, today),
                        upper.minusSeconds(86_400), upper, 86_400);
            }
            assertThat(history(body)).isEqualTo(409);
        }
    }

    @Test
    @DisplayName("257번째 과거 페이지 완료 후 가장 오래된 발행 위치를 재요청할 수 없다")
    void history_evictsOldestPublishedPosition_after256Pages() throws Exception {
        // given
        clock.now = StockDetailHistoryFixtures.NOW;
        var key = StockChartSeries.domestic(SOURCE, CODE, Interval.SECOND, null);
        var through = clock.now.truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var lower = through.minusSeconds(260L * 192);
        saveSeconds(key, lower, through);

        try (var stream = connect(request("/api/sse/member?stockDetail=true").header("X-Detail-Test", "allowed"))) {
            var epoch = event(stream, "stock-detail-stream").data().get("streamEpoch").asString();
            var selection = """
                    {"streamEpoch":"%s","selectionVersion":1,"stockCode":"005930","interval":"SECOND","rangeMonths":1}
                    """.formatted(epoch);
            assertThat(rejected(json("/api/stocks/detail-subscription", "PUT", selection)).statusCode()).isEqualTo(202);
            long version = event(stream, "stock-detail-sync").data().get("syncVersion").asLong();
            var initial = event(stream, "stock-detail-chart-complete").data();
            String first = initial.get("nextBeforeTime").asString();
            String format = """
                    {"streamEpoch":"%s","selectionVersion":1,"syncVersion":%s,"beforeTime":"%%s"}
                    """.formatted(epoch, version);
            String cursor = first;

            // when
            for (int index = 0; index < 257; index++) {
                assertThat(history(format.formatted(cursor))).isEqualTo(202);
                cursor = event(stream, "stock-detail-history-complete").data().get("nextBeforeTime").asString();
            }

            // then
            assertThat(history(format.formatted(first))).isEqualTo(409);
            assertThat(history(format.formatted(cursor))).isEqualTo(202);
            assertThat(event(stream, "stock-detail-history-complete").data().get("barCount").asInt()).isEqualTo(192);
        }
    }

    @ParameterizedTest
    @EnumSource(value = Interval.class, names = {"MINUTE", "HOUR"})
    @DisplayName("분·시봉은 발행된 시간 위치로 저장된 과거 봉을 받는다")
    void history_pagesStoredMinuteAndHourCandles(Interval interval) throws Exception {
        // given
        clock.now = StockDetailHistoryFixtures.NOW;
        var through = clock.now;
        var basis = through.atZone(StockDetailHistoryFixtures.KST).toLocalDate();
        var key = StockChartSeries.domestic(SOURCE, CODE, interval, basis);
        long width = interval == Interval.MINUTE ? 60 : 3600;
        var from = through.minusSeconds(width * 195);
        saveBars(key, from, through, width);

        try (var stream = connect(request("/api/sse/member?stockDetail=true").header("X-Detail-Test", "allowed"))) {
            var epoch = event(stream, "stock-detail-stream").data().get("streamEpoch").asString();
            var selection = """
                    {"streamEpoch":"%s","selectionVersion":1,"stockCode":"005930","interval":"%s","rangeMonths":1}
                    """.formatted(epoch, interval);
            assertThat(rejected(json("/api/stocks/detail-subscription", "PUT", selection)).statusCode()).isEqualTo(202);
            long version = event(stream, "stock-detail-sync").data().get("syncVersion").asLong();
            var initial = event(stream, "stock-detail-chart-complete").data();
            assertThat(initial.get("barCount").asInt()).isEqualTo(192);
            var cursor = initial.get("nextBeforeTime").asString();

            // when
            assertThat(history("""
                    {"streamEpoch":"%s","selectionVersion":1,"syncVersion":%s,"beforeTime":"%s"}
                    """.formatted(epoch, version, cursor))).isEqualTo(202);

            // then
            var older = event(stream, "stock-detail-history-complete").data();
            assertThat(older.get("barCount").asInt()).isEqualTo(3);
            assertThat(older.get("nextBeforeTime").asString()).isEqualTo(from.toString());
        }
    }

    @Test
    @DisplayName("일봉 이전 페이지 재요청은 최초 범위를 재전달하고 앞으로 진행한 위치를 되감지 않는다")
    void history_replaysStoredDayPage_withoutChangingForwardCursor() throws Exception {
        // given
        clock.now = StockDetailHistoryFixtures.NOW;
        var basis = clock.now.atZone(StockDetailHistoryFixtures.KST).toLocalDate();
        var daily = StockChartSeries.domestic(SOURCE, CODE, Interval.DAY, basis);
        var lower = basis.minusMonths(30).atStartOfDay(StockDetailHistoryFixtures.KST).toInstant();
        var upper = basis.plusDays(1).atStartOfDay(StockDetailHistoryFixtures.KST).toInstant();
        saveBars(daily, lower, upper, 86_400);
        try (var stream = connect(request("/api/sse/member?stockDetail=true").header("X-Detail-Test", "allowed"))) {
            var epoch = event(stream, "stock-detail-stream").data().get("streamEpoch").asString();
            var selection = """
                    {"streamEpoch":"%s","selectionVersion":1,"stockCode":"005930","interval":"DAY","rangeMonths":24}
                    """.formatted(epoch);
            assertThat(rejected(json("/api/stocks/detail-subscription", "PUT", selection)).statusCode()).isEqualTo(202);
            long version = event(stream, "stock-detail-sync").data().get("syncVersion").asLong();
            var head = event(stream, "stock-detail-chart-complete").data();
            String position = head.get("nextBefore").asString();
            String form = """
                    {"streamEpoch":"%s","selectionVersion":1,"syncVersion":%s,"before":"%%s"}
                    """.formatted(epoch, version);

            // when
            assertThat(history(form.formatted(position))).isEqualTo(202);
            var first = event(stream, "stock-detail-history-complete").data();
            var secondPosition = first.get("nextBefore").asString();
            assertThat(history(form.formatted(secondPosition))).isEqualTo(202);
            var second = event(stream, "stock-detail-history-complete").data();
            var queuedReplay = replayExecutor.pauseNext();
            assertThat(history(form.formatted(position))).isEqualTo(202);
            saveBars(daily, lower.minusSeconds(86_400), lower, 86_400);
            queuedReplay.get(5, TimeUnit.SECONDS).run();
            var replay = event(stream, "stock-detail-history-complete").data();

            // then
            assertThat(replay.get("barCount")).isEqualTo(first.get("barCount"));
            assertThat(replay.get("nextBefore")).isEqualTo(first.get("nextBefore"));
            assertThat(replay.get("snapshotId")).isNotEqualTo(first.get("snapshotId"));
            assertThat(history(form.formatted(second.get("nextBefore").asString()))).isEqualTo(202);
            assertThat(event(stream, "stock-detail-history-complete").data().get("barCount").asInt()).isPositive();
            var correctedDay = java.time.LocalDate.parse(position).minusDays(1)
                    .atStartOfDay(StockDetailHistoryFixtures.KST).toInstant();
            var correctedPrice = java.math.BigDecimal.valueOf(66_000);
            repository.save(daily, List.of(new StockChartBar(correctedDay, correctedPrice, correctedPrice, correctedPrice,
                    correctedPrice, 1, clock.now)), null);
            assertThat(history(form.formatted(position))).isEqualTo(409);
        }
    }

    @Test
    @DisplayName("첫 원천 응답의 분봉을 MySQL에 저장하고 다음 탐색에서 재호출 없이 발행한다")
    void history_savesAndReusesMinuteRows_fromFirstProviderResponse() throws Exception {
        // given
        clock.now = StockDetailHistoryFixtures.NOW;
        var last = clock.now.atZone(StockDetailHistoryFixtures.KST).toLocalDateTime().minusMinutes(1);
        var price = java.math.BigDecimal.valueOf(65_000);
        var sourceRows = java.util.stream.LongStream.rangeClosed(0, 377)
                .mapToObj(index -> last.minusMinutes(377 - index))
                .map(time -> new com.trade101.domain.stock.gateway.StockChartGateway.Row(
                        time.toLocalDate(), price, price, price, price, 1, time)).toList();
        provider.supplyIntradaySnapshot(sourceRows);

        try (var stream = connect(request("/api/sse/member?stockDetail=true").header("X-Detail-Test", "allowed"))) {
            var epoch = event(stream, "stock-detail-stream").data().get("streamEpoch").asString();
            var selection = """
                    {"streamEpoch":"%s","selectionVersion":1,"stockCode":"005930","interval":"MINUTE","rangeMonths":1}
                    """.formatted(epoch);
            assertThat(rejected(json("/api/stocks/detail-subscription", "PUT", selection)).statusCode()).isEqualTo(202);
            long version = event(stream, "stock-detail-sync").data().get("syncVersion").asLong();
            var initial = event(stream, "stock-detail-chart-complete").data();
            assertThat(initial.get("barCount").asInt()).isEqualTo(192);
            int calls = provider.calls().size();
            var key = StockChartSeries.domestic(SOURCE, CODE, Interval.MINUTE, last.toLocalDate());
            var oldest = utc(sourceRows.get(0).time());
            var nextBefore = Instant.parse(initial.get("nextBeforeTime").asString());
            var stored = repository.window(key, oldest, nextBefore, sourceRows.size()).rows();
            assertThat(stored).hasSize(186);
            assertThat(stored.stream().map(StockChartBar::start))
                    .containsExactlyInAnyOrderElementsOf(sourceRows.subList(0, 186).stream().map(row -> utc(row.time())).toList());
            assertThat(stored).allSatisfy(bar -> {
                assertThat(bar.close()).isEqualByComparingTo(price);
                assertThat(bar.volume()).isEqualTo(1);
            });

            // when
            assertThat(history("""
                    {"streamEpoch":"%s","selectionVersion":1,"syncVersion":%s,"beforeTime":"%s"}
                    """.formatted(epoch, version, initial.get("nextBeforeTime").asString()))).isEqualTo(202);
            var older = event(stream, "stock-detail-history-complete").data();

            // then
            assertThat(older.get("barCount").asInt()).isEqualTo(186);
            assertThat(provider.calls()).hasSize(calls);
        }
    }

    @Test
    @DisplayName("공급자가 소진되어도 미확인 구간 이전의 저장 봉을 연속 이력으로 보내지 않는다")
    void history_doesNotCrossUnverifiedGap_afterSourceExhaustion() throws Exception {
        // given
        clock.now = StockDetailHistoryFixtures.NOW;
        var key = StockChartSeries.domestic(SOURCE, CODE, Interval.SECOND, null);
        var through = clock.now.truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var latestFrom = through.minusSeconds(192);
        saveSeconds(key, latestFrom, through);
        saveSeconds(key, latestFrom.minusSeconds(20), latestFrom.minusSeconds(10));
        provider.exhaustBefore(latestFrom.atZone(StockDetailHistoryFixtures.KST).toLocalDateTime());
        try (var stream = connect(request("/api/sse/member?stockDetail=true").header("X-Detail-Test", "allowed"))) {
            var epoch = event(stream, "stock-detail-stream").data().get("streamEpoch").asString();
            var selection = """
                    {"streamEpoch":"%s","selectionVersion":1,"stockCode":"005930","interval":"SECOND","rangeMonths":1}
                    """.formatted(epoch);
            assertThat(rejected(json("/api/stocks/detail-subscription", "PUT", selection)).statusCode()).isEqualTo(202);
            long version = event(stream, "stock-detail-sync").data().get("syncVersion").asLong();
            var initial = event(stream, "stock-detail-chart-complete").data();

            // when
            assertThat(history("""
                    {"streamEpoch":"%s","selectionVersion":1,"syncVersion":%s,"beforeTime":"%s"}
                    """.formatted(epoch, version, initial.get("nextBeforeTime").asString()))).isEqualTo(202);

            // then
            var failure = event(stream, "stock-detail-history-error").data();
            assertThat(failure.get("reason").asString()).isEqualTo("SOURCE_GAP");
            assertThat(failure.get("beforeTime")).isEqualTo(initial.get("nextBeforeTime"));
        }
    }

    private void replaceSecondGeneration() {
        assertThat(historyJdbc.update("""
                INSERT INTO stock_chart_generations (series_id, generation, state, created_at)
                SELECT id, 2, 'ACTIVE', UTC_TIMESTAMP(6) FROM stock_chart_series
                WHERE stock_code=? AND interval_code='SECOND' AND active_generation=1
                """, CODE)).isEqualTo(1);
        assertThat(historyJdbc.update("""
                UPDATE stock_chart_series SET active_generation=2
                WHERE stock_code=? AND interval_code='SECOND' AND active_generation=1
                """, CODE)).isEqualTo(1);
    }

    private void saveSeconds(StockChartSeries key, Instant from, Instant through) {
        saveBars(key, from, through, 1);
    }

    private void saveBars(StockChartSeries key, Instant from, Instant through, long width) {
        var price = java.math.BigDecimal.valueOf(65_000);
        var rows = java.util.stream.LongStream.range(0, java.time.Duration.between(from, through).toSeconds() / width)
                .mapToObj(offset -> new StockChartBar(from.plusSeconds(offset * width), price, price, price, price, 1, clock.now))
                .toList();
        repository.save(key, rows, new StockChartCoverage(from, through, StockChartCoverage.Kind.COMPLETE, clock.now));
    }

    @Test
    @DisplayName("회원 SSE에서 저장 초봉을 먼저 받고 같은 간극을 재시도하며 연결 해제 후 보호 이벤트를 받지 않는다")
    void history_reusesStoredPages_afterGapRetry() throws Exception {
        // given
        long previousCalls = provider.calls().size();
        seedHistoryWithGap();
        provider.failNextGap();
        try (var stream = connect(request("/api/sse/member?stockDetail=true").header("X-Detail-Test", "allowed"))) {
            var streamId = event(stream, "stock-detail-stream").data().get("streamEpoch").asString();
            var selection = """
                    {"streamEpoch":"%s","selectionVersion":1,"stockCode":"005930","interval":"SECOND","rangeMonths":1}
                    """.formatted(streamId);

            // when
            assertThat(rejected(json("/api/stocks/detail-subscription", "PUT", selection)).statusCode()).isEqualTo(202);
            long version = event(stream, "stock-detail-sync").data().get("syncVersion").asLong();
            var initial = event(stream, "stock-detail-chart-complete").data();
            assertThat(initial.get("barCount").asInt()).isEqualTo(192);
            var before = initial.get("nextBeforeTime").asString();
            var gap = event(stream, "stock-detail-chart-availability").data().get("gapId").asString();
            assertThat(provider.calls()).hasSize((int) previousCalls);

            String owner = "\"streamEpoch\":\"%s\",\"selectionVersion\":1,\"syncVersion\":%s,".formatted(streamId, version);
            assertThat(history("{" + owner + "\"gapId\":\"" + gap + "\",\"beforeTime\":\"" + before + "\"}"))
                    .isEqualTo(400);
            String stale = "\"streamEpoch\":\"%s\",\"selectionVersion\":1,\"syncVersion\":%s,"
                    .formatted(streamId, version + 1);
            assertThat(history("{" + stale + "\"gapId\":\"" + gap + "\"}")).isEqualTo(409);
            var gapRequest = "{" + owner + "\"gapId\":\"" + gap + "\"}";
            var failedResponse = rejected(json("/api/stocks/detail-subscription/history", "POST", gapRequest));
            assertThat(failedResponse.statusCode()).isEqualTo(202);
            var failedTrace = failedResponse.headers().firstValue("X-Chart-Request-Id").orElseThrow();
            var gapError = event(stream, "stock-detail-history-error").data();
            assertThat(gapError.get("gapId").asString()).isEqualTo(gap);
            assertThat(gapError.get("traceId").asString()).isEqualTo(failedTrace);
            var retriedResponse = rejected(json("/api/stocks/detail-subscription/history", "POST", gapRequest));
            assertThat(retriedResponse.statusCode()).isEqualTo(202);
            var retriedTrace = retriedResponse.headers().firstValue("X-Chart-Request-Id").orElseThrow();
            var filled = event(stream, "stock-detail-history-complete").data();
            assertThat(retriedTrace).isNotEqualTo(failedTrace);
            assertThat(filled.get("traceId").asString()).isEqualTo(retriedTrace);

            // then
            assertThat(filled.get("gapResult").asString()).isEqualTo("RESOLVED");
            assertThat(filled.get("barCount").asInt()).isEqualTo(20);
            assertThat(history("{" + owner + "\"gapId\":\"" + gap + "\"}")).isEqualTo(202);
            var replay = event(stream, "stock-detail-history-complete").data();
            assertThat(replay.get("gapId").asString()).isEqualTo(gap);
            assertThat(replay.get("barCount").asInt()).isEqualTo(20);
            assertThat(replay.get("snapshotId")).isNotEqualTo(filled.get("snapshotId"));
            assertThat(history("{" + owner + "\"beforeTime\":\"" + before + "\"}")).isEqualTo(202);
            var older = event(stream, "stock-detail-history-complete").data();
            assertThat(older.get("beforeTime").asString()).isEqualTo(before);
            assertThat(older.get("barCount").asInt()).isEqualTo(192);
            assertThat(provider.calls().subList((int) previousCalls, provider.calls().size()))
                    .hasSize(2).allSatisfy(call -> assertThat(call.from()).isEqualTo(StockDetailHistoryFixtures.GAP_FROM))
                    .extracting(StockDetailHistoryFixtures.Call::traceId)
                    .containsExactly(failedTrace, retriedTrace);

            var other = """
                    {"streamEpoch":"%s","selectionVersion":2,"stockCode":"000660","interval":"SECOND","rangeMonths":1}
                    """.formatted(streamId);
            assertThat(rejected(json("/api/stocks/detail-subscription", "PUT", other)).statusCode()).isEqualTo(202);
            long otherVersion = event(stream, "stock-detail-sync").data().get("syncVersion").asLong();
            event(stream, "stock-detail-chart-complete");
            var otherGap = event(stream, "stock-detail-chart-availability").data().get("gapId").asString();
            var pendingRequest = """
                    {"streamEpoch":"%s","selectionVersion":2,"syncVersion":%s,"gapId":"%s"}
                    """.formatted(streamId, otherVersion, otherGap);
            var pause = provider.pauseGap();
            var response = CompletableFuture.supplyAsync(() -> {
                try {
                    return history(pendingRequest);
                } catch (Exception failure) {
                    throw new CompletionException(failure);
                }
            });
            try {
                pause.entered().get(5, TimeUnit.SECONDS);
                when(members.connectionVersion(7)).thenReturn(Optional.empty());
            } finally {
                pause.release().complete(null);
            }
            assertThat(response.get(5, TimeUnit.SECONDS)).isEqualTo(202);
            for (int index = 0; index < 8; index++) {
                assertThat(stream.frame()).doesNotStartWith("event: stock-detail-history-");
            }
            var otherKey = StockChartSeries.domestic(SOURCE, "000660", Interval.SECOND, null);
            assertThat(repository.window(otherKey, utc(StockDetailHistoryFixtures.GAP_FROM),
                    utc(StockDetailHistoryFixtures.GAP_THROUGH), 1).rows()).isEmpty();
        }
    }

    private void seedHistoryWithGap() {
        clock.now = StockDetailHistoryFixtures.NOW;
        for (String code : StockDetailHistoryFixtures.CODES) {
            var key = StockChartSeries.domestic(SOURCE, code, Interval.SECOND, null);
            var ranges = List.of(
                    new StockChartCoverage.Range(utc(StockDetailHistoryFixtures.FROM), utc(StockDetailHistoryFixtures.GAP_FROM)),
                    new StockChartCoverage.Range(utc(StockDetailHistoryFixtures.GAP_THROUGH), utc(StockDetailHistoryFixtures.THROUGH)));
            for (var span : ranges) {
                var rows = provider.seconds(code).stream().filter(row ->
                                !utc(row.time()).isBefore(span.from()) && utc(row.time()).isBefore(span.through()))
                        .map(row -> new StockChartBar(utc(row.time()), row.open(), row.high(), row.low(), row.close(),
                                        row.volume(), clock.now)).toList();
                repository.save(key, rows, new StockChartCoverage(span.from(), span.through(),
                        StockChartCoverage.Kind.COMPLETE, clock.now));
            }
        }
    }

    private Instant utc(java.time.LocalDateTime time) {
        return time.atZone(StockDetailHistoryFixtures.KST).toInstant();
    }

    private Event event(Stream stream, String name) throws Exception {
        for (int index = 0; index < 50; index++) {
            var next = stream.event();
            if (name.equals(next.name())) {
                return next;
            }
        }
        throw new AssertionError("Expected event " + name);
    }

    private HttpRequest.Builder json(String path, String method, String body) {
        return request(path).setHeader("Accept", "application/json").header("Content-Type", "application/json").header("X-Detail-Test", "allowed")
                .method(method, HttpRequest.BodyPublishers.ofString(body));
    }

    private int history(String body) throws Exception {
        return rejected(json("/api/stocks/detail-subscription/history", "POST", body)).statusCode();
    }

    static final class ReplayExecutor implements Executor {
        private final AtomicReference<CompletableFuture<Runnable>> next = new AtomicReference<>();

        CompletableFuture<Runnable> pauseNext() {
            var paused = new CompletableFuture<Runnable>();
            assertThat(next.compareAndSet(null, paused)).isTrue();
            return paused;
        }

        @Override
        public void execute(Runnable command) {
            var paused = next.getAndSet(null);
            if (paused == null) {
                command.run();
            } else {
                paused.complete(command);
            }
        }
    }

    @TestConfiguration
    static class FixtureConfig {
        @Bean
        @Primary
        @Qualifier("stockDetailExecutor")
        ReplayExecutor replayExecutor() {
            return new ReplayExecutor();
        }

        @Bean
        @Primary
        StockDetailHistoryFixtures historyProvider() {
            return new StockDetailHistoryFixtures();
        }
    }
}
