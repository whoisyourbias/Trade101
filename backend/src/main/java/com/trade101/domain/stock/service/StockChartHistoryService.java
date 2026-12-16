package com.trade101.domain.stock.service;

import com.trade101.global.observability.StockChartTrace;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.domain.stock.entity.StockChartBar;
import com.trade101.domain.stock.entity.StockChartCoverage;
import com.trade101.domain.stock.entity.StockChartSeries;
import com.trade101.domain.stock.gateway.StockChartGateway;
import com.trade101.domain.stock.repository.StockChartHistoryRepository;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
class StockChartHistoryService {
    private final StockChartHistoryRepository repository;
    private final StockChartGateway gateway;
    private final KrxTradingCalendar calendar;
    private final Clock clock;
    private final String source;

    @Value("${trade101.stock-chart.shared-intraday-enabled:false}")
    private boolean sharedIntraday;

    StockChartHistoryService(StockChartHistoryRepository repository, StockChartGateway gateway,
            KrxTradingCalendar calendar, Clock clock,
            @Value("${trade101.kiwoom.base-url:https://mockapi.kiwoom.com}") String source) {
        this.repository = repository;
        this.gateway = gateway;
        this.calendar = calendar;
        this.clock = clock;
        this.source = source;
    }

    boolean available() {
        return repository.available();
    }

    Optional<KrxTradingCalendar.ChartWindow> window() {
        return calendar.chartWindow(clock.instant());
    }

    StockChartHistoryRepository.Window seconds(String code, Instant lower, Instant upper) {
        return intraday(code, Interval.SECOND, null, lower, upper);
    }

    StockChartHistoryRepository.Window intraday(String code, Interval interval, LocalDate basis, Instant lower,
            Instant upper) {
        return repository.window(series(code, interval, basis), lower, upper, 193);
    }

    StockChartHistoryRepository.VersionedWindow intradayPage(String code, Interval interval, LocalDate basis,
            Instant lower, Instant upper) {
        return repository.pageWindow(series(code, interval, basis), lower, upper, 193);
    }

    Instant intradayCutoff(Interval interval) {
        return calendar.intradayStart(interval, clock.instant()).orElse(Instant.MAX);
    }

    SecondPage fillSeconds(long memberId, String code, Instant requestedFrom, Instant before,
            HistoryCursor position, BooleanSupplier current) {
        return fillIntraday(memberId, code, Interval.SECOND, null, requestedFrom, before, position, false, current);
    }

    SecondPage fillIntraday(long memberId, String code, Interval interval, LocalDate basis, Instant requestedFrom,
            Instant before, HistoryCursor continuation, boolean browsing, BooleanSupplier current) {
        var from = max(requestedFrom, intradayCutoff(interval));
        if (!from.isBefore(before)) {
            return new SecondPage(null, false, null, List.of(), 0);
        }
        var localBefore = LocalDateTime.ofInstant(before, KrxTradingCalendar.KST);
        var key = series(code, interval, basis);
        long generation = repository.version(key).generation();
        var position = Optional.ofNullable(continuation).filter(cursor -> cursor.generation() == generation)
                .map(HistoryCursor::position);
        long sourceAt = System.nanoTime();
        var localFrom = LocalDateTime.ofInstant(from, KrxTradingCalendar.KST);
        var response = !browsing && interval.tickBased()
                ? gateway.tickPage(memberId, code, localFrom, localBefore, position, current)
                : usesSharedIntraday(interval)
                        ? gateway.intradayPage(memberId, code, interval, basis, localFrom, localBefore, position, current)
                        : gateway.intradayPage(memberId, code, interval, localFrom, localBefore, position, current);
        StockChartTrace.phase("tick_source_and_decode", sourceAt);
        long processingAt = System.nanoTime();
        var checkedAt = clock.instant();
        var lower = max(from, intradayCutoff(interval));
        var ended = min(before, checkedAt.truncatedTo(ChronoUnit.SECONDS));
        var rows = response.rows().stream().filter(row -> interval.tickBased() || finalAt(row, interval, checkedAt))
                .map(row -> bar(row, interval, checkedAt))
                .filter(row -> !row.start().isBefore(lower) && row.start().isBefore(ended)).toList();
        StockChartCoverage coverage = null;
        if (response.coveredFrom() != null && response.coveredThrough() != null) {
            var start = max(lower, toInstant(response.coveredFrom()));
            var end = min(ended, toInstant(response.coveredThrough()));
            if (start.isBefore(end)) {
                var kind = rows.stream().anyMatch(row -> !row.start().isBefore(start) && row.start().isBefore(end))
                        ? StockChartCoverage.Kind.COMPLETE : StockChartCoverage.Kind.NO_TRADE;
                coverage = new StockChartCoverage(start, end, kind, checkedAt);
            }
        }
        if (!current.getAsBoolean()) {
            throw new java.util.concurrent.CancellationException();
        }
        StockChartTrace.phase("tick_bar_validation", processingAt);
        if (usesSharedIntraday(interval)) {
            var result = repository.saveSharedIntraday(key, datedSeries(code, interval, basis), rows, coverage, generation,
                    intradayCutoff(interval), checkedAt, response.adjustmentReported());
            if (result != StockChartHistoryRepository.SharedWrite.ACCEPTED) {
                return new SecondPage(response.next().orElse(null), response.exhausted(), null, List.of(), generation);
            }
            return new SecondPage(response.next().orElse(null), response.exhausted(), coverage, rows,
                    repository.version(key).generation());
        }
        long savedGeneration = repository.save(key, rows, coverage, generation, () -> intradayCutoff(interval));
        return new SecondPage(response.next().orElse(null), response.exhausted(), coverage, rows,
                savedGeneration == 0 ? generation : savedGeneration);
    }

    boolean closingVerified(String code, Instant close) {
        return repository.closingVerified(series(code, Interval.SECOND, null), close);
    }

    boolean confirmClosing(String code, Instant open, Instant close, SecondPage page) {
        return repository.recordClosingEvidence(series(code, Interval.SECOND, null), open, close, page.coverage(), page.rows(),
                page.generation());
    }

    boolean usesSharedIntraday(Interval interval) {
        return sharedIntraday && (interval == Interval.MINUTE || interval == Interval.HOUR);
    }

    void seedIntraday(String code, Interval interval, LocalDate basis, Instant now) {
        var cutoff = intradayCutoff(interval);
        if (usesSharedIntraday(interval) && cutoff.isBefore(now)) {
            var key = series(code, interval, basis);
            if (repository.version(key).generation() == 0) {
                repository.seedSharedIntraday(key, cutoff, now);
            }
        }
    }

    private StockChartSeries datedSeries(String code, Interval interval, LocalDate basis) {
        return StockChartSeries.domestic(source, code, interval, basis);
    }

    StockChartSeries series(String code, Interval interval, LocalDate basis) {
        var dated = datedSeries(code, interval, basis);
        return usesSharedIntraday(interval) ? dated.sharedIntraday() : dated;
    }

    StockChartHistoryRepository.Version version(String code, Interval interval, LocalDate basis) {
        return repository.version(series(code, interval, basis));
    }

    StockChartHistoryRepository.VersionedWindow replayWindow(String code, Interval interval, LocalDate basis,
            Instant from, Instant through) {
        return repository.versionedWindow(series(code, interval, basis), from, through, 193);
    }

    void retryCorrection(String code, Interval interval, LocalDate basis) {
        repository.retryCorrection(series(code, interval, basis), clock.instant());
    }

    StockChartHistoryRepository.Window dateWindow(String code, Interval interval, LocalDate basis,
            LocalDate from, LocalDate through) {
        return repository.window(series(code, interval, basis), day(from), day(through.plusDays(1)), 193);
    }

    List<DateRange> missingDates(StockChartHistoryRepository.Window window, Interval interval, LocalDate from, LocalDate through) {
        var missing = new java.util.ArrayList<DateRange>();
        for (var range : StockChartCoverage.missing(day(from), day(through.plusDays(1)), window.coverage())) {
            var start = koreanDate(range.from());
            var end = koreanDate(range.through()).minusDays(1);
            if (interval == Interval.DAY) {
                // 거래일 사이에 끼인 휴장일은 원천의 한 연속 구간으로 처리한다.
                while (!start.isAfter(end) && calendar.closedDay(start)) {
                    start = start.plusDays(1);
                }
                while (!end.isBefore(start) && calendar.closedDay(end)) {
                    end = end.minusDays(1);
                }
            }
            if (!start.isAfter(end)) {
                missing.add(new DateRange(start, end));
            }
        }
        return List.copyOf(missing);
    }

    void saveDates(String code, Interval interval, LocalDate basis, LocalDate from, LocalDate through,
            StockChartGateway.AdjustedPage page, Instant checkedAt, long generation) {
        var closedThrough = completedBefore(interval, through);
        var rows = page.rows().stream().filter(row -> finalAt(row, interval, checkedAt))
                .map(row -> bar(row, interval, checkedAt)).toList();
        var start = page.checkedFrom() == null
                ? rows.stream().map(StockChartBar::start).min(Instant::compareTo).orElse(closedThrough)
                : day(page.checkedFrom());
        start = max(day(from), start);
        var kind = rows.isEmpty() ? StockChartCoverage.Kind.NO_TRADE : StockChartCoverage.Kind.COMPLETE;
        var coverage = start.isBefore(closedThrough) ? new StockChartCoverage(start, closedThrough, kind, checkedAt) : null;
        repository.save(series(code, interval, basis), rows, coverage, generation);
    }

    private static LocalDate koreanDate(Instant value) {
        return value.atZone(KrxTradingCalendar.KST).toLocalDate();
    }

    record DateRange(LocalDate from, LocalDate through) {}

    StockChartHistoryRepository.SharedWrite saveIntraday(String code, Interval interval, LocalDate basis, StockChartGateway.IntradaySnapshot snapshot,
            Instant checkedAt, long expectedGeneration) {
        var cutoff = intradayCutoff(interval);
        var completed = snapshot.rows().stream().filter(row -> finalAt(row, interval, checkedAt))
                .map(row -> bar(row, interval, checkedAt)).filter(row -> !row.start().isBefore(cutoff))
                .sorted(Comparator.comparing(StockChartBar::start)).toList();
        StockChartCoverage coverage = null;
        if (snapshot.contiguous() && !completed.isEmpty()) {
            coverage = new StockChartCoverage(completed.get(0).start(),
                    completed.get(completed.size() - 1).start().plusSeconds(1), StockChartCoverage.Kind.COMPLETE, checkedAt);
        }
        var key = series(code, interval, basis);
        if (usesSharedIntraday(interval)) {
            return repository.saveSharedIntraday(key, datedSeries(code, interval, basis), completed, coverage,
                    expectedGeneration, cutoff, checkedAt, snapshot.adjustmentReported());
        }
        repository.save(key, completed, coverage, expectedGeneration, () -> intradayCutoff(interval));
        return StockChartHistoryRepository.SharedWrite.ACCEPTED;
    }

    private boolean finalAt(StockChartGateway.Row row, Interval interval, Instant now) {
        if (row.time() != null) {
            long seconds = interval == Interval.HOUR ? 3600 : 60;
            if (calendar.open(now)) {
                return !now.isBefore(toInstant(row.time()).plusSeconds(seconds));
            }
        }
        var today = now.atZone(KrxTradingCalendar.KST).toLocalDate();
        if (calendar.end(calendar.start(row.date(), interval), interval).isBefore(today)) {
            return true;
        }
        return calendar.periodClose(row.date(), interval).filter(close -> !now.isBefore(close.plusSeconds(60))).isPresent();
    }

    private Instant completedBefore(Interval interval, LocalDate through) {
        var now = clock.instant();
        var today = now.atZone(KrxTradingCalendar.KST).toLocalDate();
        var active = calendar.start(today, interval);
        if (through.isBefore(active)
                || calendar.periodClose(today, interval).filter(close -> !now.isBefore(close.plusSeconds(60))).isPresent()) {
            return day(through.plusDays(1));
        }
        return day(active);
    }

    private StockChartBar bar(StockChartGateway.Row row, Interval interval, Instant checkedAt) {
        var start = row.time() == null ? day(calendar.start(row.date(), interval)) : toInstant(row.time());
        return new StockChartBar(start, row.open(), row.high(), row.low(), row.close(), row.volume(), checkedAt);
    }

    Instant cutoff() {
        return window().orElseThrow(() -> new BusinessException(ErrorCode.STOCK_DETAIL_SELECTION_CONFLICT)).retentionFrom();
    }

    @Scheduled(fixedDelay = 60000, scheduler = "stockChartMaintenanceScheduler")
    void expire() {
        window().ifPresent(window -> repository.expireSeconds(window.retentionFrom()));
        repository.removeReplacedGenerations();
    }

    private static Instant day(LocalDate date) {
        return date.atStartOfDay(KrxTradingCalendar.KST).toInstant();
    }

    private static Instant toInstant(LocalDateTime value) {
        return value.atZone(KrxTradingCalendar.KST).toInstant();
    }

    private static Instant max(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }

    private static Instant min(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }

    record HistoryCursor(long generation, StockChartGateway.TickPosition position) {}

    record SecondPage(StockChartGateway.TickPosition next, boolean exhausted, StockChartCoverage coverage,
                      List<StockChartBar> rows, long generation) {
        HistoryCursor continuation() {
            return next == null ? null : new HistoryCursor(generation, next);
        }
    }
}
