package com.trade101.domain.stock.service;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.stock.dto.StockDetailSelectionRequest;
import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.domain.stock.entity.StockChartBar;
import com.trade101.domain.stock.entity.StockChartCoverage;
import com.trade101.domain.stock.entity.StockChartSeries;
import com.trade101.domain.stock.gateway.StockChartGateway;
import com.trade101.domain.stock.repository.StockChartHistoryRepository;
import com.trade101.domain.stock.service.StockDetailSelectionService.Sync;
import com.trade101.global.observability.StockChartTrace;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

class StockChartReuseIntegrationTest {
    private static final String CODE = "005930";
    private static final Instant NOW = Instant.parse("2026-12-15T04:30:00Z");

    @Test
    @DisplayName("실시간과 1초봉을 왕복하고 서비스를 재생성해도 MySQL에 확정한 구간은 원천에 다시 요청하지 않는다")
    void begin_reusesConfirmedSeconds_acrossModesAndServiceRestart() throws Exception {
        // given
        var logger = (Logger) LoggerFactory.getLogger(StockChartTrace.class);
        var previous = logger.getLevel();
        var captured = new ListAppender<ILoggingEvent>();
        captured.start();
        logger.setLevel(Level.DEBUG);
        logger.addAppender(captured);
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            var dataSource = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(dataSource).load().migrate();
            var beans = new DefaultListableBeanFactory();
            beans.registerSingleton("jdbcTemplate", new JdbcTemplate(dataSource));

            var calendar = new KrxTradingCalendar(new JsonMapper());
            var gateway = mock(StockChartGateway.class);
            var selections = mock(StockDetailSelectionService.class);
            when(selections.selected(any())).thenReturn(true);
            when(selections.current(any())).thenReturn(true);
            var trace = new ArrayList<String>();
            var timestamps = new ArrayList<Object>();
            var barCounts = new ArrayList<Object>();
            doAnswer(call -> {
                BooleanSupplier valid = call.getArgument(3);
                if (valid.getAsBoolean()) {
                    trace.add("snapshot");
                    Map<String, Object> payload = call.getArgument(2);
                    timestamps.add(payload.get("observedAt"));
                    barCounts.add(payload.get("barCount"));
                }
                return null;
            }).when(selections).send(any(), eq("stock-detail-chart-complete"), any(), any());
            when(gateway.tickPage(eq(1L), eq(CODE), any(), any(), any(), any())).thenAnswer(call -> {
                trace.add("source");
                LocalDateTime before = call.getArgument(3);
                var endOfSession = LocalDateTime.parse("2026-12-15T15:30:00");
                var rowTime = (before.isAfter(endOfSession) ? endOfSession : before).minusSeconds(1);
                var value = BigDecimal.valueOf(100);
                var row = new StockChartGateway.Row(rowTime.toLocalDate(), value, value, value, value, 2, rowTime);
                return new StockChartGateway.TickPage(List.of(row), rowTime, before, Optional.empty(), false);
            });

            // when
            var initial = chart(beans, gateway, selections, calendar, NOW);
            initial.begin(selection(Interval.SECOND));
            initial.begin(selection(Interval.SECOND));
            var reopened = chart(beans, gateway, selections, calendar, NOW);
            reopened.begin(selection(Interval.SECOND));
            reopened.begin(selection(Interval.SECOND));
            var stale = chart(beans, gateway, selections, calendar, NOW.plusSeconds(16));
            stale.begin(selection(Interval.SECOND));

            // then
            assertThat(trace).containsExactly("source", "snapshot", "snapshot", "snapshot", "snapshot",
                    "snapshot", "source", "snapshot");
            assertThat(timestamps.subList(0, 5)).containsOnly(NOW.toString());
            assertThat(barCounts).containsExactly(1, 1, 1, 1, 1, 2);
            assertThat(timestamps.get(5)).isEqualTo(NOW.plusSeconds(16).toString());

            var afterClose = Instant.parse("2026-12-15T06:31:00Z");
            chart(beans, gateway, selections, calendar, afterClose.minusSeconds(5)).begin(selection(Interval.SECOND));
            chart(beans, gateway, selections, calendar, afterClose).begin(selection(Interval.SECOND));
            verify(gateway, times(4)).tickPage(eq(1L), eq(CODE), any(), any(), any(), any());

            var minuteTime = LocalDateTime.parse("2026-12-15T15:29:00");
            var value = BigDecimal.valueOf(101);
            var minute = new StockChartGateway.Row(minuteTime.toLocalDate(), value, value, value, value, 2, minuteTime);
            when(gateway.intradaySnapshot(eq(1L), eq(CODE), eq(Interval.MINUTE), any(), any(), any()))
                    .thenReturn(new StockChartGateway.IntradaySnapshot(List.of(minute), true));
            chart(beans, gateway, selections, calendar, afterClose).begin(selection(Interval.MINUTE));
            chart(beans, gateway, selections, calendar, afterClose.plusSeconds(1)).begin(selection(Interval.MINUTE));
            verify(gateway, times(1)).intradaySnapshot(eq(1L), eq(CODE), eq(Interval.MINUTE), any(), any(), any());
            var phases = captured.list.stream().map(ILoggingEvent::getFormattedMessage)
                    .filter(line -> line.contains("traceId=chart-mysql-fixture ")).toList();
            assertThat(phases).anyMatch(line -> line.contains("phase=db_connection_and_transaction_begin "))
                    .anyMatch(line -> line.contains("phase=db_read_sql "))
                    .anyMatch(line -> line.contains("phase=db_write_sql "))
                    .anyMatch(line -> line.contains("phase=db_commit "))
                    .anyMatch(line -> line.contains("phase=tick_bar_validation "));
        } finally {
            logger.detachAppender(captured);
            logger.setLevel(previous);
            captured.stop();
        }
    }

    @Test
    @DisplayName("날짜 차트는 저장된 금요일 봉을 먼저 발행하고 월요일 누락만 조회한다")
    void begin_fillsOnlyUnconfirmedDates_afterPublishingStoredBars() throws Exception {
        // given
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            var dataSource = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(dataSource).load().migrate();
            var beans = new DefaultListableBeanFactory();
            beans.registerSingleton("jdbcTemplate", new JdbcTemplate(dataSource));

            var friday = LocalDate.parse("2026-12-11");
            var monday = friday.plusDays(3);
            var fridayStart = friday.atStartOfDay(KrxTradingCalendar.KST).toInstant();
            var saturdayStart = friday.plusDays(1).atStartOfDay(KrxTradingCalendar.KST).toInstant();
            var value = BigDecimal.valueOf(100);
            var series = StockChartSeries.domestic("mock", CODE, Interval.DAY, monday);
            var repository = beans.createBean(StockChartHistoryRepository.class);
            repository.save(series, List.of(new StockChartBar(fridayStart, value, value, value, value, 2, NOW.minusSeconds(1))),
                    new StockChartCoverage(fridayStart, saturdayStart, StockChartCoverage.Kind.COMPLETE, NOW.minusSeconds(1)));

            var calendar = new KrxTradingCalendar(new JsonMapper());
            var gateway = mock(StockChartGateway.class);
            var selections = mock(StockDetailSelectionService.class);
            when(selections.selected(any())).thenReturn(true);
            when(selections.current(any())).thenReturn(true);
            var trace = new ArrayList<Object>();
            doAnswer(call -> {
                if (((BooleanSupplier) call.getArgument(3)).getAsBoolean()) {
                    trace.add(((Map<?, ?>) call.getArgument(2)).get("barCount"));
                }
                return null;
            }).when(selections).send(any(), eq("stock-detail-chart-complete"), any(), any());
            when(gateway.adjustedPage(eq(1L), eq(CODE), eq(Interval.DAY), eq(monday), eq(monday), eq(monday), any(), any()))
                    .thenAnswer(call -> {
                        trace.add("source");
                        var row = new StockChartGateway.Row(monday, value, value, value, value, 2);
                        return new StockChartGateway.AdjustedPage(List.of(row), Optional.empty(), monday, true);
                    });

            // when
            for (int index = 0; index < 2; index++) {
                var sync = mock(Sync.class);
                when(sync.memberId()).thenReturn(1L);
                when(sync.request()).thenReturn(new StockDetailSelectionRequest(UUID.randomUUID(), index + 1, CODE,
                        Interval.DAY, 1, friday, monday));
                chart(beans, gateway, selections, calendar, NOW).begin(sync);
            }

            // then
            assertThat(trace).containsExactly(1, "source", 2, 2);
            verify(gateway, times(1)).adjustedPage(eq(1L), eq(CODE), eq(Interval.DAY), eq(monday),
                    eq(monday), eq(monday), any(), any());

            var historical = LocalDate.parse("2014-01-06");
            for (var interval : List.of(Interval.DAY, Interval.WEEK, Interval.MONTH)) {
                var from = calendar.start(historical, interval);
                when(gateway.adjustedPage(eq(1L), eq(CODE), eq(interval), eq(historical), eq(from), eq(historical), any(), any()))
                        .thenReturn(new StockChartGateway.AdjustedPage(
                                List.of(new StockChartGateway.Row(historical, value, value, value, value, 2)),
                                Optional.empty(), from, true));
                for (int index = 0; index < 2; index++) {
                    var sync = mock(Sync.class);
                    when(sync.memberId()).thenReturn(1L);
                    when(sync.request()).thenReturn(new StockDetailSelectionRequest(UUID.randomUUID(), index + 1,
                            CODE, interval, 1, historical, historical));
                    chart(beans, gateway, selections, calendar, NOW).begin(sync);
                }
                verify(gateway, times(1)).adjustedPage(eq(1L), eq(CODE), eq(interval), eq(historical), eq(from),
                        eq(historical), any(), any());
            }
            assertThat(trace.subList(4, trace.size())).containsExactly(1, 1, 1, 1, 1, 1);
        }
    }

    @Test
    @DisplayName("저장 이력을 쓰는 지정 기간도 시작일 이전의 지표 계산용 봉을 보내고 표시 과거 조회는 시작일에서 멈춘다")
    void contextHistory_publishesBarsBeforeSelectedStart_storedDates() throws Exception {
        // given
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            var dataSource = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(dataSource).load().migrate();
            var beans = new DefaultListableBeanFactory();
            beans.registerSingleton("jdbcTemplate", new JdbcTemplate(dataSource));
            var friday = LocalDate.parse("2026-12-11");
            var monday = friday.plusDays(3);
            var value = BigDecimal.valueOf(100);
            var calendar = new KrxTradingCalendar(new JsonMapper());
            var gateway = mock(StockChartGateway.class);
            when(gateway.adjustedPage(eq(1L), eq(CODE), eq(Interval.DAY), eq(monday), any(), any(), any(), any()))
                    .thenAnswer(call -> {
                        LocalDate through = call.getArgument(5);
                        var row = new StockChartGateway.Row(through, value, value, value, value, 2);
                        return new StockChartGateway.AdjustedPage(List.of(row), Optional.empty(), call.getArgument(4), false);
                    });
            var selections = mock(StockDetailSelectionService.class);
            when(selections.selected(any())).thenReturn(true);
            when(selections.current(any())).thenReturn(true);
            var parts = new ArrayList<Map<?, ?>>();
            var completes = new ArrayList<Map<?, ?>>();
            doAnswer(call -> {
                if (((BooleanSupplier) call.getArgument(3)).getAsBoolean()) {
                    parts.addAll(call.getArgument(1));
                    completes.add(call.getArgument(2));
                }
                return null;
            }).when(selections).sendHistory(any(), any(), any(), any());
            var sync = mock(Sync.class);
            when(sync.memberId()).thenReturn(1L);
            when(sync.traceId()).thenReturn("chart-context-fixture");
            when(sync.request()).thenReturn(new StockDetailSelectionRequest(UUID.randomUUID(), 1, CODE,
                    Interval.DAY, 1, friday, monday));
            var identity = new Identity(1, 1, "");
            var service = chart(beans, gateway, selections, calendar, NOW);
            service.begin(sync);

            // when
            service.contextHistory(identity, UUID.randomUUID(), 1, 0, friday);

            // then
            var bars = (List<?>) parts.get(0).get("bars");
            var bar = (StockDetailChartPublisher.Bar) bars.get(bars.size() - 1);
            assertThat(bar.startDate()).isBefore(friday);
            assertThat(completes.get(0).get("before")).isEqualTo(friday.toString());
            assertThat(LocalDate.parse((String) completes.get(0).get("nextBefore"))).isBefore(friday.minusMonths(6));
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.history(identity, UUID.randomUUID(), 1, 0, friday))
                    .isInstanceOfSatisfying(com.trade101.global.error.BusinessException.class, failure -> assertThat(
                            failure.getErrorCode()).isEqualTo(com.trade101.global.error.ErrorCode.STOCK_DETAIL_SELECTION_CONFLICT));
        }
    }

    @Test
    @DisplayName("화면이 없는 시리즈도 마감 60초 뒤 원천 실패를 재시도하고 종료 초봉을 저장한다")
    void maintenance_confirmsClosedSecond_afterLeaseRetry() throws Exception {
        // given
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            var dataSource = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(dataSource).load().migrate();
            var beans = new DefaultListableBeanFactory();
            beans.registerSingleton("jdbcTemplate", new JdbcTemplate(dataSource));
            var repository = beans.createBean(StockChartHistoryRepository.class);
            var calendar = new KrxTradingCalendar(new JsonMapper());
            var gateway = mock(StockChartGateway.class);
            var close = Instant.parse("2026-12-15T06:30:00Z");
            var oldTime = close.minusSeconds(1);
            var oldPrice = BigDecimal.valueOf(100);
            var finalPrice = BigDecimal.valueOf(101);
            var key = StockChartSeries.domestic("mock", CODE, Interval.SECOND, null);
            repository.save(key, List.of(new StockChartBar(oldTime, oldPrice, oldPrice, oldPrice, oldPrice, 2, close)), null);
            repository.scheduleClosing("mock", close, close.minusSeconds(90));
            var due = close.plusSeconds(60);
            var leased = repository.claimMaintenance("mock", due, StockChartHistoryRepository.MaintenanceKind.CLOSE);
            assertThat(leased).isNotNull();
            var otherWorker = beans.createBean(StockChartHistoryRepository.class);
            assertThat(otherWorker.claimMaintenance("mock", due, StockChartHistoryRepository.MaintenanceKind.CLOSE)).isNull();
            repository.finishMaintenance(leased, due, close);
            var basis = close.atZone(KrxTradingCalendar.KST).toLocalDate();
            var dateKey = StockChartSeries.domestic("mock", CODE, Interval.DAY, basis);
            var dateTime = basis.atStartOfDay(KrxTradingCalendar.KST).toInstant();
            repository.save(dateKey, List.of(new StockChartBar(dateTime, oldPrice, oldPrice, oldPrice, oldPrice, 2, close)), null);
            var dateRow = new StockChartGateway.Row(basis, finalPrice, finalPrice, finalPrice, finalPrice, 3);
            when(gateway.maintenancePage(eq(CODE), eq(Interval.DAY), eq(basis), eq(basis), eq(basis), any()))
                    .thenReturn(new StockChartGateway.AdjustedPage(List.of(dateRow), Optional.empty(), basis, true));
            var local = LocalDateTime.ofInstant(oldTime, KrxTradingCalendar.KST);
            var terminal = new StockChartGateway.Row(local.toLocalDate(), finalPrice, finalPrice, finalPrice, finalPrice, 3, local);
            when(gateway.maintenanceTicks(eq(CODE), any(), any(), any()))
                    .thenThrow(new IllegalStateException("Temporary provider failure"))
                    .thenReturn(new StockChartGateway.TickPage(List.of(terminal), local, local.plusSeconds(2), Optional.empty(), false));

            // when
            for (var delay : new long[]{59, 60, 119, 120}) {
                var clock = Clock.fixed(close.plusSeconds(delay), ZoneOffset.UTC);
                new StockChartMaintenanceService(repository, gateway, calendar, clock, "mock", true).confirmClosing();
            }

            // then
            verify(gateway, times(2)).maintenanceTicks(eq(CODE), any(), any(), any());
            verify(gateway).maintenancePage(eq(CODE), eq(Interval.DAY), eq(basis), eq(basis), eq(basis), any());
            assertThat(repository.window(dateKey, dateTime, close, 1).rows()).singleElement()
                    .satisfies(row -> assertThat(row.close()).isEqualByComparingTo(finalPrice));
            assertThat(repository.window(key, oldTime, close.plusSeconds(1), 1).rows()).singleElement()
                    .satisfies(row -> {
                        assertThat(row.close()).isEqualByComparingTo(finalPrice);
                        assertThat(row.checkedAt()).isEqualTo(close.plusSeconds(120));
                    });
        }
    }

    @Test
    @DisplayName("200봉이 넘는 초봉 간극을 재조회 없이 같은 식별자로 끝까지 읽는다")
    void history_pagesWideGap_withoutChangingEarlierCursor() throws Exception {
        // given
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            var dataSource = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(dataSource).load().migrate();
            var beans = new DefaultListableBeanFactory();
            beans.registerSingleton("jdbcTemplate", new JdbcTemplate(dataSource));
            var repository = beans.createBean(StockChartHistoryRepository.class);
            var calendar = new KrxTradingCalendar(new JsonMapper());
            var gateway = mock(StockChartGateway.class);
            var selections = mock(StockDetailSelectionService.class);
            when(selections.selected(any())).thenReturn(true);
            when(selections.current(any())).thenReturn(true);
            var key = StockChartSeries.domestic("mock", CODE, Interval.SECOND, null);
            var price = BigDecimal.valueOf(100);
            var first = NOW.minusSeconds(222);
            var newest = NOW.minusSeconds(1);
            for (var time : List.of(first, newest)) {
                repository.save(key, List.of(new StockChartBar(time, price, price, price, price, 5, NOW)),
                        new StockChartCoverage(time, time.plusSeconds(1), StockChartCoverage.Kind.COMPLETE, NOW));
            }
            var gaps = new ArrayList<String>();
            doAnswer(invocation -> {
                var fields = (Map<?, ?>) invocation.getArgument(2);
                if ("FILLING_GAP".equals(fields.get("reason"))) {
                    gaps.add((String) fields.get("gapId"));
                }
                return null;
            }).when(selections).send(any(), eq("stock-detail-chart-availability"), any());
            var pages = new ArrayList<Map<?, ?>>();
            doAnswer(invocation -> {
                if (((BooleanSupplier) invocation.getArgument(3)).getAsBoolean()) {
                    pages.add(invocation.getArgument(2));
                }
                return null;
            }).when(selections).sendHistory(any(), any(), any(), any());
            var lower = LocalDateTime.ofInstant(first.plusSeconds(1), KrxTradingCalendar.KST);
            var upper = LocalDateTime.ofInstant(newest, KrxTradingCalendar.KST);
            var rows = java.util.stream.IntStream.range(0, 220).mapToObj(offset -> {
                var time = lower.plusSeconds(offset);
                return new StockChartGateway.Row(time.toLocalDate(), price, price, price, price, 5, time);
            }).toList();
            when(gateway.tickPage(eq(1L), eq(CODE), eq(lower), eq(upper), any(), any()))
                    .thenReturn(new StockChartGateway.TickPage(rows, lower, upper, Optional.empty(), false));

            // when
            var active = chart(beans, gateway, selections, calendar, NOW);
            var sync = selection(Interval.SECOND);
            active.begin(sync);
            var epoch = sync.request().streamEpoch();
            var identity = new Identity(1L, 1L, "");
            var gapId = gaps.get(0);
            active.tickHistory(identity, epoch, 1L, 1L, null, gapId, null);
            var next = Instant.parse((String) pages.get(0).get("gapNextBefore"));
            active.tickHistory(identity, epoch, 1L, 1L, null, gapId, next);

            // then
            assertThat(pages).hasSize(2);
            assertThat(pages.get(0).get("barCount")).isEqualTo(192);
            assertThat(pages.get(0).get("gapResult")).isNull();
            assertThat(pages.get(1).get("barCount")).isEqualTo(28);
            assertThat(pages.get(1).get("gapResult")).isEqualTo("RESOLVED");
            assertThat(pages).allSatisfy(page -> assertThat(page.get("nextBeforeTime")).isNull());
            verify(gateway, times(1)).tickPage(eq(1L), eq(CODE), eq(lower), eq(upper), any(), any());
        }
    }

    @Test
    @DisplayName("지난 거래일을 늦게 확인해도 당일 마감을 끝내지 않고 이번 마감의 연속 키를 이어간다")
    void begin_confirmsSessionTail_usingContinuationAndSessionEvidence() throws Exception {
        // given
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            var dataSource = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(dataSource).load().migrate();
            var beans = new DefaultListableBeanFactory();
            beans.registerSingleton("jdbcTemplate", new JdbcTemplate(dataSource));
            var repository = beans.createBean(StockChartHistoryRepository.class);
            var calendar = new KrxTradingCalendar(new JsonMapper());
            var gateway = mock(StockChartGateway.class);
            var selections = mock(StockDetailSelectionService.class);
            when(selections.selected(any())).thenReturn(true);
            when(selections.current(any())).thenReturn(true);
            var close = Instant.parse("2026-12-15T06:30:00Z");
            var now = new java.util.concurrent.atomic.AtomicReference<>(close.plusSeconds(60));
            var clock = clock(now);
            var past = close.minusSeconds(86400);
            var price = BigDecimal.valueOf(100);
            var series = StockChartSeries.domestic("mock", CODE, Interval.SECOND, null);
            repository.save(series, List.of(new StockChartBar(past, price, price, price, price, 2, now.get())), null);
            var terminal = LocalDateTime.ofInstant(close, KrxTradingCalendar.KST);
            var row = new StockChartGateway.Row(terminal.toLocalDate(), price, price, price, price, 3, terminal);
            var cursor = new StockChartGateway.TickPosition("carry", row, terminal, java.util.Set.of("carry"));
            when(gateway.tickPage(eq(1L), eq(CODE), any(), any(), eq(Optional.empty()), any()))
                    .thenReturn(new StockChartGateway.TickPage(List.of(), terminal.plusSeconds(1), terminal.plusSeconds(1),
                            Optional.of(cursor), false));
            when(gateway.tickPage(eq(1L), eq(CODE), any(), any(), eq(Optional.of(cursor)), any()))
                    .thenReturn(new StockChartGateway.TickPage(List.of(row), terminal, terminal.plusSeconds(1), Optional.empty(), false));

            // when
            var active = chart(beans, gateway, selections, calendar, clock);
            active.begin(selection(Interval.SECOND));
            assertThat(repository.closingVerified(series, close)).isFalse();
            now.set(close.plusSeconds(75));
            active.check();

            // then
            verify(gateway).tickPage(eq(1L), eq(CODE), any(), any(), eq(Optional.empty()), any());
            verify(gateway).tickPage(eq(1L), eq(CODE), any(), any(), eq(Optional.of(cursor)), any());
            assertThat(repository.closingVerified(series, close)).isTrue();
            assertThat(repository.window(series, close, close.plusSeconds(1), 1).rows()).hasSize(1);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("장중 첫 조회와 마감 확인에서 얻은 확정 이력을 먼저 보내고 미완성 초부터 같은 선택의 연속조회를 잇는다")
    void tickHistory_continuesLatestPage_afterServingStoredPrefix(boolean afterClose) throws Exception {
        // given
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            var dataSource = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(dataSource).load().migrate();
            var beans = new DefaultListableBeanFactory();
            beans.registerSingleton("jdbcTemplate", new JdbcTemplate(dataSource));
            var gateway = mock(StockChartGateway.class);
            var selections = mock(StockDetailSelectionService.class);
            when(selections.selected(any())).thenReturn(true);
            when(selections.current(any())).thenReturn(true);
            var latest = afterClose ? Instant.parse("2026-12-15T06:30:00Z") : NOW.minusSeconds(1);
            var upper = LocalDateTime.ofInstant(latest.plusSeconds(1), KrxTradingCalendar.KST);
            var price = BigDecimal.valueOf(100);
            int count = afterClose ? 227 : 385;
            var rows = java.util.stream.IntStream.rangeClosed(1, count).mapToObj(offset -> {
                var time = upper.minusSeconds(offset);
                return new StockChartGateway.Row(time.toLocalDate(), price, price, price, price, 2, time);
            }).toList();
            // 장중에는 첫 확정 봉 직전에 거래가 없는 1초까지 확인된 경우를 재현한다.
            int boundaryOffset = afterClose ? count - 1 : count;
            var oldest = upper.minusSeconds(boundaryOffset + 1);
            var partial = new StockChartGateway.Row(oldest.toLocalDate(), price, price, price, price, 3,
                    oldest.minusSeconds(1));
            var cursor = new StockChartGateway.TickPosition("carry", partial, partial.time(), java.util.Set.of("carry"),
                    upper.toLocalDate());
            var completed = new StockChartGateway.Row(partial.date(), price, price, price, price, 7, partial.time());
            when(gateway.tickPage(eq(1L), eq(CODE), any(), eq(upper), eq(Optional.empty()), any()))
                    .thenReturn(new StockChartGateway.TickPage(rows, oldest, upper, Optional.of(cursor), false));
            when(gateway.intradayPage(eq(1L), eq(CODE), eq(Interval.SECOND), any(), eq(oldest), eq(Optional.of(cursor)), any()))
                    .thenReturn(new StockChartGateway.TickPage(List.of(completed), completed.time(), oldest,
                            Optional.empty(), true));
            var pages = new ArrayList<Map<?, ?>>();
            doAnswer(invocation -> {
                if (((BooleanSupplier) invocation.getArgument(3)).getAsBoolean()) {
                    pages.add(invocation.getArgument(2));
                }
                return null;
            }).when(selections).sendHistory(any(), any(), any(), any());
            var now = new java.util.concurrent.atomic.AtomicReference<>(afterClose ? latest.plusSeconds(60) : NOW);
            var active = chart(beans, gateway, selections, new KrxTradingCalendar(new JsonMapper()), clock(now));
            var sync = selection(Interval.SECOND);
            var epoch = sync.request().streamEpoch();
            var identity = new Identity(1L, 1L, "");

            // when
            active.begin(sync);
            now.set(now.get().plusSeconds(16));
            active.check();
            active.tickHistory(identity, epoch, 1L, 1L, latest.minusSeconds(191), null, null);
            verify(gateway, times(1)).tickPage(eq(1L), eq(CODE), any(), any(), any(), any());
            verify(gateway, org.mockito.Mockito.never()).intradayPage(any(Long.class), any(), any(), any(), any(), any(), any());
            if (!afterClose) {
                var truncated = latest.minusSeconds(383);
                assertThat(pages.get(0).get("nextBeforeTime")).isEqualTo(truncated.toString());
                active.tickHistory(identity, epoch, 1L, 1L, truncated, null, null);
            }
            var boundary = latest.minusSeconds(boundaryOffset);
            assertThat(pages.get(pages.size() - 1).get("nextBeforeTime")).isEqualTo(boundary.toString());
            active.tickHistory(identity, epoch, 1L, 1L, boundary, null, null);

            // then
            verify(gateway).intradayPage(eq(1L), eq(CODE), eq(Interval.SECOND), any(), eq(oldest), eq(Optional.of(cursor)), any());
            assertThat(pages).extracting(page -> (Integer) page.get("barCount")).containsExactlyElementsOf(
                    afterClose ? List.of(35, 1) : List.of(192, 1, 1));
            var repository = beans.createBean(StockChartHistoryRepository.class);
            var series = StockChartSeries.domestic("mock", CODE, Interval.SECOND, null);
            assertThat(repository.window(series, boundary.minusSeconds(1), boundary, 1).rows())
                    .singleElement().satisfies(bar -> assertThat(bar.volume()).isEqualTo(7));
        }
    }

    @Test
    @DisplayName("개장으로 대기 중인 초봉 스냅샷의 하한이 바뀌면 새 ID로 다시 발행한다")
    void begin_rebuildsQueuedLatestSnapshot_afterNewSessionOpens() throws Exception {
        // given
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            var dataSource = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(dataSource).load().migrate();
            var beans = new DefaultListableBeanFactory();
            beans.registerSingleton("jdbcTemplate", new JdbcTemplate(dataSource));
            var repository = beans.createBean(StockChartHistoryRepository.class);
            var calendar = new KrxTradingCalendar(new JsonMapper());
            var gateway = mock(StockChartGateway.class);
            var selections = mock(StockDetailSelectionService.class);
            when(selections.selected(any())).thenReturn(true);
            when(selections.current(any())).thenReturn(true);
            var opening = Instant.parse("2026-12-16T00:00:00Z");
            var now = new java.util.concurrent.atomic.AtomicReference<>(opening.minusSeconds(1));
            var cutoff = calendar.chartWindow(now.get()).orElseThrow().retentionFrom();
            var close = Instant.parse("2026-12-15T06:30:00Z");
            var price = BigDecimal.valueOf(100);
            var series = StockChartSeries.domestic("mock", CODE, Interval.SECOND, null);
            var last = new StockChartBar(close, price, price, price, price, 2, close.plusSeconds(60));
            var tail = new StockChartCoverage(close, close.plusSeconds(1), StockChartCoverage.Kind.COMPLETE, last.checkedAt());
            repository.save(series, List.of(new StockChartBar(cutoff, price, price, price, price, 2, cutoff.plusSeconds(1))), null);
            repository.save(series, List.of(last), tail);
            long generation = repository.version(series).generation();
            assertThat(repository.recordClosingEvidence(series, close.minusSeconds(23400), close, tail, List.of(last),
                    generation + 1)).isFalse();
            assertThat(repository.closingVerified(series, close)).isFalse();
            assertThat(repository.recordClosingEvidence(series, close.minusSeconds(23400), close, tail, List.of(last),
                    generation)).isTrue();
            var queued = new ArrayList<BooleanSupplier>();
            var payloads = new ArrayList<Map<?, ?>>();
            doAnswer(invocation -> {
                queued.add(invocation.getArgument(3));
                payloads.add(invocation.getArgument(2));
                return null;
            }).when(selections).send(any(), eq("stock-detail-chart-complete"), any(), any());

            // when
            chart(beans, gateway, selections, calendar, clock(now)).begin(selection(Interval.SECOND));
            now.set(opening);
            assertThat(queued.get(0).getAsBoolean()).isFalse();

            // then
            assertThat(payloads).hasSize(2);
            assertThat(payloads.get(0).get("snapshotId")).isNotEqualTo(payloads.get(1).get("snapshotId"));
            assertThat(payloads.get(1).get("barCount")).isEqualTo(1);
            assertThat(queued.get(1).getAsBoolean()).isTrue();
        }
    }

    private Clock clock(java.util.concurrent.atomic.AtomicReference<Instant> now) {
        return new Clock() {
            @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return Clock.fixed(instant(), zone); }
            @Override public Instant instant() { return now.get(); }
        };
    }

    private StockDetailChartService chart(DefaultListableBeanFactory beans, StockChartGateway gateway,
            StockDetailSelectionService selections, KrxTradingCalendar calendar, Instant now) {
        return chart(beans, gateway, selections, calendar, Clock.fixed(now, ZoneOffset.UTC));
    }

    private StockDetailChartService chart(DefaultListableBeanFactory beans, StockChartGateway gateway,
            StockDetailSelectionService selections, KrxTradingCalendar calendar, Clock clock) {
        var repository = beans.createBean(StockChartHistoryRepository.class);
        var historyBeans = new DefaultListableBeanFactory();
        historyBeans.registerSingleton("history", new StockChartHistoryService(repository, gateway, calendar, clock, "mock"));
        return new StockDetailChartService(selections, gateway, calendar, new StockDetailChartPublisher(selections), Runnable::run,
                clock, mock(StockDetailMetrics.class), historyBeans.getBeanProvider(StockChartHistoryService.class));
    }

    private Sync selection(Interval interval) {
        var sync = mock(Sync.class);
        when(sync.memberId()).thenReturn(1L);
        when(sync.version()).thenReturn(1L);
        when(sync.traceId()).thenReturn("chart-mysql-fixture");
        when(sync.request()).thenReturn(new StockDetailSelectionRequest(UUID.randomUUID(), 1, CODE, interval, 1));
        return sync;
    }
}
