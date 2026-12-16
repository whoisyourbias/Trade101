package com.trade101.domain.stock.service;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.domain.stock.entity.StockChartBar;
import com.trade101.domain.stock.entity.StockChartCoverage;
import com.trade101.domain.stock.gateway.StockChartGateway;
import com.trade101.domain.stock.repository.StockChartHistoryRepository;
import com.trade101.global.observability.StockChartTrace;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
class StockChartMaintenanceService {
    private static final Logger log = LoggerFactory.getLogger(StockChartMaintenanceService.class);
    private final StockChartHistoryRepository repository;
    private final StockChartGateway gateway;
    private final KrxTradingCalendar calendar;
    private final Clock clock;
    private final String source;
    private final boolean enabled;
    private final Map<Long, ClosingPosition> closingPositions = new java.util.concurrent.ConcurrentHashMap<>();

    private record ClosingPosition(Instant close, Instant from, long generation, StockChartGateway.TickPosition cursor) {}

    StockChartMaintenanceService(StockChartHistoryRepository repository, StockChartGateway gateway,
            KrxTradingCalendar calendar, Clock clock,
            @Value("${trade101.kiwoom.base-url:https://mockapi.kiwoom.com}") String source,
            @Value("${trade101.stock-chart.maintenance-enabled:false}") boolean enabled) {
        this.repository = repository;
        this.gateway = gateway;
        this.calendar = calendar;
        this.clock = clock;
        this.source = source;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelay = 5000, scheduler = "stockChartMaintenanceScheduler")
    void run() {
        if (!enabled || !repository.available()) {
            return;
        }
        var job = repository.claimMaintenance(source, clock.instant());
        if (job == null) {
            return;
        }
        try (var trace = StockChartTrace.open("chart-correction-" + job.token())) {
            check(job);
        } catch (RuntimeException failure) {
            repository.failMaintenance(job, clock.instant());
            log.warn("stock_chart_maintenance_retry type={}", failure.getClass().getSimpleName());
        }
    }

    @Scheduled(fixedDelay = 5000, scheduler = "stockChartMaintenanceScheduler")
    void confirmClosing() {
        if (!enabled || !repository.available()) {
            return;
        }
        var now = clock.instant();
        var chartWindow = calendar.chartWindow(now);
        var latestClose = calendar.latestClosedSession(now);
        if (chartWindow.isEmpty() || latestClose.isEmpty()) {
            return;
        }
        var cutoff = chartWindow.orElseThrow().retentionFrom();
        var close = latestClose.orElseThrow();
        repository.scheduleClosing(source, close, cutoff);
        var closingDay = close.atZone(KrxTradingCalendar.KST).toLocalDate();
        for (var interval : List.of(Interval.DAY, Interval.WEEK, Interval.MONTH)) {
            if (calendar.periodClose(closingDay, interval).filter(close::equals).isPresent()) {
                repository.scheduleDatedClosing(source, interval, closingDay, close);
            }
        }
        var job = repository.claimMaintenance(source, now, StockChartHistoryRepository.MaintenanceKind.CLOSE);
        if (job == null) {
            return;
        }
        try (var trace = StockChartTrace.open("chart-close-" + job.token())) {
            if (job.key().interval() == Interval.SECOND) {
                confirmClosing(job, cutoff, close);
            } else {
                confirmDatedClosing(job);
            }
        } catch (RuntimeException failure) {
            repository.failMaintenance(job, clock.instant());
            log.warn("stock_chart_close_retry type={}", failure.getClass().getSimpleName());
        }
    }

    private void confirmClosing(StockChartHistoryRepository.MaintenanceJob job, Instant cutoff, Instant latestClose) {
        var close = job.from() == null || job.from().isBefore(cutoff) ? latestClose : job.from();
        var next = calendar.nextSessionClose(close).orElse(null);
        var sessionOpen = calendar.sessionOpen(close.atZone(KrxTradingCalendar.KST).toLocalDate());
        var through = close.plusSeconds(1);
        var version = repository.version(job.key());
        if (repository.closingVerified(job.key(), close)) {
            closingPositions.remove(job.id());
            repository.completeClosing(job, List.of(), null, version.generation(), clock.instant(), next, this::currentCutoff);
            return;
        }
        var position = closingPositions.get(job.id());
        if (position != null && (!position.close().equals(close) || position.generation() != version.generation())) {
            closingPositions.remove(job.id());
            position = null;
        }
        var lower = position == null ? repository.window(job.key(), sessionOpen, through, 1).rows().stream()
                .findFirst().map(StockChartBar::start).orElse(sessionOpen) : position.from();
        var page = gateway.maintenanceTicks(job.key().code(),
                LocalDateTime.ofInstant(lower, KrxTradingCalendar.KST),
                LocalDateTime.ofInstant(through, KrxTradingCalendar.KST),
                Optional.ofNullable(position).map(ClosingPosition::cursor));
        var now = clock.instant();
        var rows = page.rows().stream().filter(row -> row.time() != null).map(row -> {
            var start = row.time().atZone(KrxTradingCalendar.KST).toInstant();
            return new StockChartBar(start, row.open(), row.high(), row.low(), row.close(), row.volume(), now);
        }).filter(row -> !row.start().isBefore(sessionOpen) && row.start().isBefore(through)).toList();
        StockChartCoverage coverage = null;
        if (page.coveredFrom() != null && page.coveredThrough() != null) {
            var start = page.coveredFrom().atZone(KrxTradingCalendar.KST).toInstant();
            var end = page.coveredThrough().atZone(KrxTradingCalendar.KST).toInstant();
            if (start.isBefore(end)) {
                coverage = new StockChartCoverage(start, end,
                        rows.isEmpty() ? StockChartCoverage.Kind.NO_TRADE : StockChartCoverage.Kind.COMPLETE, now);
            }
        }
        long savedGeneration = repository.save(job.key(), rows, coverage, version.generation(), this::currentCutoff);
        if (repository.recordClosingEvidence(job.key(), sessionOpen, close, coverage, rows, savedGeneration)) {
            closingPositions.remove(job.id());
            repository.completeClosing(job, List.of(), null, version.generation(), now, next, this::currentCutoff);
        } else if (page.next().isPresent()) {
            closingPositions.put(job.id(), new ClosingPosition(close, lower, version.generation(), page.next().orElseThrow()));
            repository.finishMaintenance(job, now.plusSeconds(5), close);
        } else {
            closingPositions.remove(job.id());
            repository.failMaintenance(job, now);
        }
    }

    private void confirmDatedClosing(StockChartHistoryRepository.MaintenanceJob job) {
        var key = job.key();
        var basis = basisDate(key.basisDateKey());
        var from = calendar.start(basis, key.interval());
        var start = from.atStartOfDay(KrxTradingCalendar.KST).toInstant();
        var through = basis.plusDays(1).atStartOfDay(KrxTradingCalendar.KST).toInstant();
        var version = repository.version(key);
        if (version.correction() != null) {
            throw new IllegalStateException("Dated closing history is being corrected");
        }
        var existing = repository.window(key, start, through, 1).rows();
        if (!existing.isEmpty() && !existing.get(0).checkedAt().isBefore(job.from().plusSeconds(60))) {
            repository.completeClosing(job, List.of(), null, version.generation(), clock.instant(), null, null);
            return;
        }
        var result = gateway.maintenancePage(key.code(), key.interval(), basis, from, basis,
                StockChartGateway.AdjustedPosition.start());
        var checkedAt = clock.instant();
        var candle = result.rows().stream().filter(row -> calendar.start(row.date(), key.interval()).equals(from))
                .findFirst().orElseThrow(() -> new IllegalStateException("Final date bar is not verified"));
        var bar = new StockChartBar(start, candle.open(), candle.high(), candle.low(), candle.close(), candle.volume(), checkedAt);
        var coverage = new StockChartCoverage(start, through, StockChartCoverage.Kind.COMPLETE, checkedAt);
        repository.completeClosing(job, List.of(bar), coverage, version.generation(), checkedAt, null, null);
    }

    private static LocalDate basisDate(int basis) {
        return LocalDate.of(basis / 10000, basis / 100 % 100, basis % 100);
    }

    private Instant currentCutoff() {
        return calendar.chartWindow(clock.instant()).orElseThrow().retentionFrom();
    }

    private void check(StockChartHistoryRepository.MaintenanceJob job) {
        var version = repository.version(job.key());
        var correction = version.correction();
        var previous = correction == null ? repository.maintenanceBars(job, 32)
                : repository.maintenanceBars(job, correction, 32);
        var now = clock.instant();
        if (previous.isEmpty()) {
            if (correction != null) {
                throw new IllegalStateException("Correction comparison history is unavailable");
            }
            repository.finishMaintenance(job, now.plus(Duration.ofDays(1)), null);
            return;
        }
        var first = previous.get(0).start();
        var last = previous.get(previous.size() - 1).start();
        var fresh = compare(job, first, last);
        verifyComparable(previous, fresh);
        var checked = clock.instant();
        if (correction != null) {
            if (!repository.replaceCorrection(job, List.copyOf(fresh.values()), correction, checked, version)) {
                repository.finishMaintenance(job, checked.plusSeconds(5), job.from());
                return;
            }
        } else {
            var changed = previous.stream().filter(bar -> changed(bar, fresh.get(bar.start()))).toList();
            if (!changed.isEmpty()) {
                var firstChanged = changed.get(0).start();
                var endChanged = changed.get(changed.size() - 1).start().atZone(KrxTradingCalendar.KST)
                        .toLocalDate().plusDays(1).atStartOfDay(KrxTradingCalendar.KST).toInstant();
                repository.markCorrection(job, new StockChartCoverage.Range(firstChanged, endChanged), checked);
                repository.finishMaintenance(job, checked.plusSeconds(5), firstChanged);
                return;
            }
        }
        repository.finishMaintenance(job, checked.plusSeconds(5), last.plusSeconds(1));
    }

    private Map<Instant, StockChartBar> compare(StockChartHistoryRepository.MaintenanceJob job, Instant from, Instant last) {
        var key = job.key();
        var basisDate = basisDate(key.basisDateKey());
        var fromDate = from.atZone(KrxTradingCalendar.KST).toLocalDate();
        var throughDate = last.atZone(KrxTradingCalendar.KST).toLocalDate();
        var result = gateway.maintenancePage(key.code(), key.interval(), basisDate, fromDate, throughDate,
                StockChartGateway.AdjustedPosition.start());
        var checked = clock.instant();
        var fresh = new HashMap<Instant, StockChartBar>();
        for (var row : result.rows()) {
            var start = calendar.start(row.date(), key.interval()).atStartOfDay(KrxTradingCalendar.KST).toInstant();
            if (!start.isBefore(from) && !start.isAfter(last)) {
                fresh.put(start, new StockChartBar(start, row.open(), row.high(), row.low(), row.close(),
                        row.volume(), checked));
            }
        }
        return fresh;
    }

    private void verifyComparable(List<StockChartBar> previous, Map<Instant, StockChartBar> fresh) {
        if (previous.stream().anyMatch(bar -> !fresh.containsKey(bar.start()))) {
            throw new IllegalStateException("Incomplete comparison range");
        }
    }

    private boolean changed(StockChartBar old, StockChartBar next) {
        return old.open().compareTo(next.open()) != 0 || old.high().compareTo(next.high()) != 0
                || old.low().compareTo(next.low()) != 0 || old.close().compareTo(next.close()) != 0
                || old.volume() != next.volume();
    }
}
