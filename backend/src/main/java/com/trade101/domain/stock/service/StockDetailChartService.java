package com.trade101.domain.stock.service;

import com.trade101.global.observability.StockChartTrace;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.stock.gateway.StockChartGateway;
import com.trade101.domain.stock.service.StockChartHistoryService.HistoryCursor;
import com.trade101.domain.stock.entity.StockChartBar;
import com.trade101.domain.stock.entity.StockChartCoverage;
import com.trade101.domain.stock.repository.StockChartHistoryRepository;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import com.trade101.domain.stock.gateway.StockChartGateway.AdjustedPosition;
import com.trade101.domain.stock.dto.StockDetailSelectionRequest;
import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.global.error.ErrorCode;
import java.util.UUID;
import com.trade101.global.error.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.trade101.domain.stock.gateway.StockTradeReceived;
import com.trade101.domain.stock.service.StockDetailChartPublisher.Bar;
import com.trade101.domain.stock.service.StockDetailSelectionService.Sync;
import com.trade101.global.sse.SseEventPublisher.MemberEvent;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class StockDetailChartService {
    private static final Logger log = LoggerFactory.getLogger(StockDetailChartService.class);
    private static final int DISPLAY_PAGE_MONTHS = 6;
    private final Map<Long, Pending> charts = new ConcurrentHashMap<>();
    private final StockDetailSelectionService selections;
    private final StockChartGateway gateway;
    private final KrxTradingCalendar calendar;
    private final StockDetailChartPublisher publisher;
    private final Executor executor;
    private final Clock clock;
    private final StockDetailMetrics metrics;
    private final StockChartHistoryService history;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private StockChartRequestPriority requestPriority;

    StockDetailChartService(StockDetailSelectionService selections, StockChartGateway gateway, KrxTradingCalendar calendar,
            StockDetailChartPublisher publisher, @Qualifier("stockDetailExecutor") Executor executor, Clock clock, StockDetailMetrics metrics,
            ObjectProvider<StockChartHistoryService> historyProvider) {
        this.selections = selections;
        this.gateway = gateway;
        this.calendar = calendar;
        this.publisher = publisher;
        this.executor = executor;
        this.clock = clock;
        this.metrics = metrics;
        history = historyProvider.getIfAvailable();
    }

    @EventListener
    void begin(Sync sync) {
        var request = sync.request();
        var now = clock.instant();
        LocalDate today = now.atZone(KrxTradingCalendar.KST).toLocalDate();
        LocalDate adjustmentBaseDate = request.interval().intraday() ? null
                : request.endDate() == null ? today : request.endDate();
        var pending = new Pending(sync, adjustmentBaseDate);
        charts.put(sync.memberId(), pending);
        publishWindow(pending, now);
        schedule(pending, now);
    }

    @EventListener
    void trade(MemberEvent incoming) {
        if (!(incoming.event().data() instanceof StockTradeReceived trade)
                || trade.exchange() != StockTradeReceived.Exchange.KRX) {
            return;
        }
        var pending = charts.get(incoming.event().audience().memberId());
        if (pending != null && pending.sync.request().streamEpoch().equals(incoming.streamId())
                && pending.sync.request().stockCode().equals(trade.subscriptionCode())) {
            synchronized (pending) {
                var interval = pending.sync.request().interval();
                pending.schedule.trade();
                if (interval.tickBased()) {
                    recordTick(pending, trade, incoming.event().receivedAt());
                }
            }
        }
    }

    private void recordTick(Pending pending, StockTradeReceived trade, Instant received) {
        if (trade.tradeTime() == null || trade.currentPrice() == null || trade.tradeQuantity() == null
                || trade.tradeQuantity() <= 0 || !calendar.open(received)) {
            return;
        }
        var date = received.atZone(KrxTradingCalendar.KST).toLocalDate();
        Instant time = date.atTime(trade.tradeTime()).atZone(KrxTradingCalendar.KST).toInstant();
        if (time.isAfter(received) || pending.restTime != null && !time.isAfter(pending.restTime)) {
            return;
        }
        if (!date.equals(pending.tradeDate)) {
            pending.tradeDate = date;
            pending.cumulativeVolume = null;
        }
        if (trade.cumulativeVolume() != null) {
            if (pending.cumulativeVolume != null && trade.cumulativeVolume() <= pending.cumulativeVolume) {
                return;
            }
            pending.cumulativeVolume = trade.cumulativeVolume();
        }
        var price = trade.currentPrice();
        pending.ticks.compute(time, (ignored, old) -> old == null
                ? new Bar(date, date, price, price, price, price, trade.tradeQuantity(), "IN_PROGRESS", time)
                : new Bar(date, date, old.open(), old.high().max(price), old.low().min(price), price,
                        old.volume() + trade.tradeQuantity(), "IN_PROGRESS", time));
        if (pending.ticks.size() > 192) {
            pending.ticks.pollFirstEntry();
        }
    }

    private void sendTicks(Pending pending, Instant now) {
        synchronized (pending) {
            if (!pending.sync.request().interval().tickBased() || pending.rest == null || pending.ticks.isEmpty()
                    || now.isBefore(pending.nextTick)) {
                return;
            }
            publish(pending, withTicks(pending, now), now, null);
            pending.nextTick = now.plusMillis(500);
        }
    }

    private List<Bar> withTicks(Pending pending, Instant now) {
        var cutoff = usesStoredTicks(pending) ? pending.retentionFrom : null;
        var merged = new ArrayList<>(pending.rest.stream()
                .filter(bar -> cutoff == null || !bar.time().isBefore(cutoff)).toList());
        for (var bar : pending.ticks.values()) {
            if (cutoff != null && bar.time().isBefore(cutoff)) {
                continue;
            }
            if (!now.isBefore(bar.time().plusSeconds(1))) {
                bar = new Bar(bar.startDate(), bar.endDate(), bar.open(), bar.high(), bar.low(), bar.close(),
                        bar.volume(), usesStoredTicks(pending) ? "UNKNOWN" : "FINAL", bar.time());
            }
            merged.add(bar);
        }
        return List.copyOf(merged.subList(Math.max(0, merged.size() - 192), merged.size()));
    }

    @Scheduled(fixedDelay = 250)
    void check() {
        var now = clock.instant();
        for (var pending : charts.values()) {
            if (selections.selected(pending.sync)) {
                publishWindow(pending, now);
                checkCorrection(pending, now);
                sendTicks(pending, now);
                schedule(pending, now);
            } else {
                charts.remove(pending.sync.memberId(), pending);
            }
        }
    }

    private void checkCorrection(Pending pending, Instant now) {
        if (!stored() || pending.adjustmentBaseDate == null || now.isBefore(pending.nextCorrectionCheck)) {
            return;
        }
        pending.nextCorrectionCheck = now.plusSeconds(2);
        var request = pending.sync.request();
        var state = history.version(request.stockCode(), request.interval(), pending.adjustmentBaseDate);
        if (state.correction() != null && (!state.correction().equals(pending.correction)
                || pending.correctionFailed != state.correctionFailed())) {
            pending.correction = state.correction();
            pending.correctionFailed = state.correctionFailed();
            selections.send(pending.sync, "stock-detail-chart-availability", Map.of(
                    "operation", "CORRECTION", "operationId", "adjusted-" + state.generation(),
                    "reason", state.correctionFailed() ? "CORRECTION_FAILED" : "CORRECTION_PENDING", "from", state.correction().from().toString(),
                    "through", state.correction().through().toString()));
        }
        long previous = pending.sourceGeneration;
        pending.sourceGeneration = state.generation();
        if (previous > 0 && previous != state.generation()) {
            selections.restart(pending.sync);
        }
    }

    private void schedule(Pending pending, Instant now) {
        var request = pending.sync.request();
        LocalDate today = now.atZone(KrxTradingCalendar.KST).toLocalDate();
        if (!request.interval().intraday() && request.endDate() == null
                && today.isAfter(pending.adjustmentBaseDate)) {
            selections.restart(pending.sync);
            return;
        }
        boolean includesToday = request.endDate() == null || request.endDate().equals(today);
        var close = includesToday ? calendar.periodClose(today, request.interval()).orElse(null) : null;
        synchronized (pending) {
            if (!pending.schedule.start(now, includesToday && calendar.open(now), close)) {
                return;
            }
        }
        try {
            long queuedAt = System.nanoTime();
            executeChart(pending.sync, () -> {
                metrics.phase("executor_queue", queuedAt);
                load(pending);
            });
        } catch (RejectedExecutionException failure) {
            log.warn("stock_detail_chart_executor_full");
            failed(pending);
        }
    }

    private StockChartGateway.SelectionGuard selectionGuard(Sync sync) {
        return new StockChartGateway.SelectionGuard(() -> selections.current(sync), sync.invalidated());
    }

    private void executeChart(Sync sync, Runnable task) {
        executeChart(sync.traceId(), task);
    }

    private void executeChart(String traceId, Runnable task) {
        var priority = requestPriority;
        var reservation = priority == null ? null : priority.userRequest();
        try {
            executor.execute(() -> {
                try (reservation; var trace = StockChartTrace.open(traceId)) {
                    task.run();
                }
            });
        } catch (RuntimeException failure) {
            if (reservation != null) {
                reservation.close();
            }
            throw failure;
        }
    }

    private void load(Pending pending) {
        Sync sync = pending.sync;
        if (!selections.current(sync)) {
            return;
        }
        var request = sync.request();
        LocalDate today = LocalDate.now(clock.withZone(KrxTradingCalendar.KST));
        LocalDate date = request.interval().intraday() ? today : pending.adjustmentBaseDate;
        if (request.interval().intraday() && !request.interval().tickBased()) {
            if (pending.intradayBasis != null && !pending.intradayBasis.equals(date)) {
                selections.restart(sync);
                return;
            }
            pending.intradayBasis = date;
        }
        LocalDate from = request.interval().intraday()
                ? calendar.intradayStart(request.interval(), clock.instant())
                        .map(start -> start.atZone(KrxTradingCalendar.KST).toLocalDate()).orElse(date)
                : date.minusMonths(request.startDate() == null ? Math.min(request.rangeMonths(), 6) : 6);
        if (request.startDate() != null && request.startDate().isAfter(from)) {
            from = request.startDate();
        }
        try {
            metrics.count("chart_lookup");
            var interval = request.interval();
            checkCorrection(pending, clock.instant());
            if (!selections.selected(sync)) {
                return;
            }
            if (pending.correction != null && pending.revision > 0) {
                synchronized (pending) {
                    pending.schedule.finish(clock.instant(), true);
                }
                return;
            }
            if (usesStoredTicks(pending)) {
                loadStoredTicks(pending);
                return;
            }
            LocalDate boundary = calendar.start(from, interval);
            if (stored() && (interval == Interval.MINUTE || interval == Interval.HOUR)
                    && pending.revision == 0 && showStoredIntraday(pending, from, date)) {
                return;
            }
            if (stored() && !interval.intraday()) {
                loadStoredDates(pending, boundary, date);
                return;
            }
            var initial = !interval.intraday() && pending.revision == 0
                    ? gateway.adjustedPage(sync.memberId(), request.stockCode(), interval, date, boundary, date,
                            AdjustedPosition.start(), selectionGuard(sync))
                    : null;
            StockChartGateway.IntradaySnapshot snapshot = null;
            long intradayGeneration = 0;
            List<StockChartGateway.Row> rows;
            if (stored() && interval.intraday()) {
                intradayGeneration = history.version(request.stockCode(), interval, date).generation();
                snapshot = gateway.intradaySnapshot(sync.memberId(), request.stockCode(), interval, from, date,
                        selectionGuard(sync));
                if (snapshot == null) {
                    failed(pending);
                    return;
                }
                rows = snapshot.rows();
            } else {
                rows = initial == null
                        ? gateway.load(sync.memberId(), request.stockCode(), interval, from, date, selectionGuard(sync))
                        : initial.rows();
            }
            var visible = snapshot == null ? rows : rows.subList(Math.max(0, rows.size() - 192), rows.size());
            var mapped = bars(visible, interval, from);
            Instant checkedAt = clock.instant();
            if (mapped.size() > 192) {
                log.warn("stock_detail_chart_exceeds_maximum_bars size={}", mapped.size());
                failed(pending);
                return;
            }
            if (!selections.current(sync)) {
                return;
            }
            if (!interval.intraday() && changedOlderPrices(pending, mapped)) {
                selections.restart(sync);
                return;
            }
            if (snapshot != null) {
                var stored = history.saveIntraday(request.stockCode(), interval, date, snapshot, checkedAt, intradayGeneration);
                if (stored == StockChartHistoryRepository.SharedWrite.REPLACED) {
                    selections.restart(sync);
                    return;
                }
                if (stored == StockChartHistoryRepository.SharedWrite.HELD) {
                    failed(pending);
                    return;
                }
            }
            synchronized (pending) {
                if (request.interval().tickBased()) {
                    pending.rest = mapped;
                    pending.restTime = mapped.isEmpty() ? null : mapped.get(mapped.size() - 1).time();
                    if (pending.restTime != null) {
                        pending.ticks.headMap(pending.restTime, true).clear();
                    }
                    mapped = withTicks(pending, checkedAt);
                }
                boolean allowEarlier = initial != null && initial.next().isPresent()
                        && (request.startDate() == null || boundary.isAfter(calendar.start(request.startDate(), interval)));
                LocalDate firstPage = allowEarlier ? boundary : null;
                if (!publish(pending, mapped, checkedAt, firstPage)) {
                    log.warn("stock_detail_chart_snapshot_exceeds_frame_budget size={}", mapped.size());
                    failed(pending);
                    return;
                }
                if (allowEarlier) {
                    pending.historyPosition = initial.next().orElseThrow();
                } else if (initial != null && request.startDate() != null && initial.next().isPresent()) {
                    rememberContextCursor(pending, boundary, initial.next());
                }
                pending.schedule.finish(checkedAt, true);
            }
        } catch (java.util.concurrent.CancellationException ignored) {
            // 선택이 바뀐 작업에는 오류 이벤트를 보내지 않는다.
        } catch (RuntimeException failure) {
            log.warn("stock_detail_chart_failed type={} code={} source={}", failure.getClass().getSimpleName(),
                    failure instanceof BusinessException business ? business.getErrorCode() : null,
                    failure.getStackTrace().length == 0 ? null : failure.getStackTrace()[0]);
            failed(pending);
        }
    }

    private boolean stored() {
        return history != null && history.available();
    }

    private boolean usesStoredTicks(Pending pending) {
        return stored() && pending.sync.request().interval().tickBased();
    }

    private void publishWindow(Pending pending, Instant now) {
        var interval = pending.sync.request().interval();
        if (!stored() || !interval.intraday() || now.isBefore(pending.refreshWindowAt)) {
            return;
        }
        calendar.intradayWindow(interval, now).ifPresent(window -> {
            synchronized (pending) {
                pending.refreshWindowAt = window.retentionSchedule().isEmpty() ? window.validUntil()
                        : window.retentionSchedule().get(0).effectiveAt();
                pending.gaps.prune(window.retentionFrom(), now);
                if (!window.retentionFrom().equals(pending.retentionFrom)) {
                    pending.retentionFrom = window.retentionFrom();
                    selections.send(pending.sync, "stock-detail-chart-window", Map.of(
                            "retentionFrom", window.retentionFrom().toString(), "serverNow", now.toString(),
                            "retentionSchedule", window.retentionSchedule(), "validUntil", window.validUntil().toString()));
                }
            }
        });
    }

    private void loadStoredTicks(Pending pending) {
        var sync = pending.sync;
        var code = sync.request().stockCode();
        var now = clock.instant();
        var date = now.atZone(KrxTradingCalendar.KST).toLocalDate();
        var sessionClose = calendar.periodClose(date, Interval.SECOND)
                .filter(close -> !now.isBefore(calendar.sessionOpen(date)))
                .or(() -> calendar.latestClosedSession(now));
        var before = now.truncatedTo(ChronoUnit.SECONDS);
        if (sessionClose.isPresent() && before.isAfter(sessionClose.orElseThrow().plusSeconds(1))) {
            before = sessionClose.orElseThrow().plusSeconds(1);
        }
        var from = history.cutoff();
        long reading = System.nanoTime();
        var stored = history.seconds(code, from, before);
        metrics.phase("history_read", reading);
        if (!stored.rows().isEmpty()) {
            applyStoredTicks(pending, stored, now);
        }
        var newest = stored.rows().stream().map(StockChartBar::start).max(Instant::compareTo);
        var finalCheckAt = sessionClose.map(close -> close.plusSeconds(60));
        boolean finalCheckDue = finalCheckAt.filter(at -> !now.isBefore(at)).isPresent();
        Instant closing = finalCheckDue ? sessionClose.orElseThrow() : null;
        if (closing != null && history.closingVerified(code, closing)) {
            finishStoredTicks(pending, now);
            return;
        }

        var fill = pending.latestTickFill;
        if (fill != null && (!java.util.Objects.equals(fill.closing(), closing)
                || fill.position().generation() != history.version(code, Interval.SECOND, null).generation())) {
            fill = null;
            pending.latestTickFill = null;
        }
        if (fill == null) {
            if (closing != null) {
                var sessionOpen = calendar.sessionOpen(closing.atZone(KrxTradingCalendar.KST).toLocalDate());
                var lower = newest.filter(time -> !time.isBefore(sessionOpen)).orElse(sessionOpen);
                fill = new TickFill(new StockChartCoverage.Range(lower, before), null, closing);
            } else {
                var fillFrom = newest.map(value -> value.plusSeconds(1)).orElse(from);
                var missing = StockChartCoverage.missing(fillFrom, before, stored.coverage());
                if (missing.isEmpty()) {
                    finishStoredTicks(pending, now);
                    return;
                }
                fill = new TickFill(missing.get(missing.size() - 1), null, null);
            }
        }
        var range = fill.range();
        metrics.count("chart_history_source_fill");
        long sourceStart = System.nanoTime();
        var result = history.fillSeconds(sync.memberId(), code, range.from(), range.through(), fill.position(),
                selectionGuard(sync));
        boolean complete = result.next() == null;
        if (closing != null && selections.current(sync)) {
            var open = calendar.sessionOpen(closing.atZone(KrxTradingCalendar.KST).toLocalDate());
            complete = history.confirmClosing(code, open, closing, result);
        }
        // 장중 첫 조회로 최신 화면을 채웠다면 이후 페이지는 탐색에서만 이어 받는다.
        // 기존 봉과의 간극이나 마감 검증이 남은 경우에는 최신 보충을 계속한다.
        if (closing == null && newest.isEmpty() && result.rows().size() >= 192 && result.coverage() != null
                && !result.coverage().through().isBefore(range.through())
                && result.coverage().from().isAfter(range.from())) {
            complete = true;
        }
        // 마지막 초의 일부 체결은 다음 공급 페이지에 이어질 수 있다.
        if (complete && result.next() != null && result.coverage() != null
                && result.coverage().from().isAfter(range.from())) {
            pending.tickPositions.put(result.coverage().from(), result.continuation());
        }
        pending.latestTickFill = complete || result.next() == null ? null
                : new TickFill(range, result.continuation(), closing);
        metrics.phase("source_fill_and_store", sourceStart);
        applyStoredTicks(pending, history.seconds(code, history.cutoff(), before), clock.instant());
        synchronized (pending) {
            if (pending.latestTickFill != null) {
                pending.schedule.continueAfter(clock.instant());
            } else {
                pending.schedule.finish(clock.instant(), complete);
            }
        }
    }

    private void finishStoredTicks(Pending pending, Instant now) {
        metrics.count("chart_history_reuse");
        synchronized (pending) {
            pending.schedule.finish(now, true);
        }
    }

    private record TickFill(StockChartCoverage.Range range, HistoryCursor position, Instant closing) {}

    private void loadStoredDates(Pending pending, LocalDate from, LocalDate through) {
        var sync = pending.sync;
        var request = sync.request();
        var interval = request.interval();
        var cached = history.dateWindow(request.stockCode(), interval, pending.adjustmentBaseDate, from, through);
        var missing = history.missingDates(cached, interval, from, through);
        boolean earlier = request.startDate() == null || from.isAfter(calendar.start(request.startDate(), interval));
        if (!cached.rows().isEmpty() && !missing.isEmpty() && pending.revision == 0 && pending.correction == null) {
            publishDated(pending, storedBars(cached, interval), observed(cached, clock.instant()), null);
        }
        var result = fillDates(pending, cached, missing, interval, from);
        synchronized (pending) {
            LocalDate next = pending.dateLoaded ? pending.historyBefore : datedNext(pending, from, earlier, result);
            if (selections.current(sync) && publishDated(pending, result.bars(), result.checkedAt(), next)) {
                if (!pending.dateLoaded && !earlier) {
                    rememberContextCursor(pending, from, Optional.empty());
                }
                pending.dateLoaded = true;
                pending.schedule.finish(clock.instant(), true);
            }
        }
    }

    private LocalDate datedNext(Pending pending, LocalDate from, boolean earlier, DatedResult result) {
        if (!earlier) {
            return null;
        }
        if (!result.exhausted()) {
            return from;
        }
        var request = pending.sync.request();
        var lower = request.startDate() == null ? from.minusMonths(request.rangeMonths())
                : calendar.start(request.startDate(), request.interval());
        var older = history.dateWindow(request.stockCode(), request.interval(), pending.adjustmentBaseDate,
                lower, from.minusDays(1));
        return older.rows().isEmpty() ? null : from;
    }

    private boolean publishDated(Pending pending, List<Bar> bars, Instant checkedAt, LocalDate next) {
        synchronized (pending) {
            if (!selections.current(pending.sync)) {
                return false;
            }
            if (!pending.failed && bars.equals(pending.last) && java.util.Objects.equals(next, pending.historyBefore)) {
                return true;
            }
            long revision = pending.revision + 1;
            var metadata = next == null ? Map.<String, Object>of() : Map.<String, Object>of("nextBefore", next.toString());
            if (!publisher.publishSnapshot(pending.sync, "stock-detail-chart", bars, revision, checkedAt, metadata,
                    Map.of(), latestSnapshotGuard(pending, bars, revision), () -> pending.dateCompletionAdmitted = true)) {
                failed(pending);
                return false;
            }
            pending.revision = revision;
            pending.last = bars;
            pending.historyBefore = next;
            pending.failed = false;
            return true;
        }
    }

    private DatedResult fillDates(Pending pending, StockChartHistoryRepository.Window cached,
            List<StockChartHistoryService.DateRange> missing, Interval interval, LocalDate from) {
        var sync = pending.sync;
        var request = sync.request();
        var merged = new TreeMap<LocalDate, Bar>();
        storedBars(cached, interval).forEach(bar -> merged.put(bar.startDate(), bar));
        Instant checkedAt = observed(cached, clock.instant());
        boolean exhausted = false;
        for (int i = missing.size() - 1; pending.correction == null && i >= 0; i--) {
            var range = missing.get(i);
            var page = gateway.adjustedPage(sync.memberId(), request.stockCode(), interval,
                    pending.adjustmentBaseDate, range.from(), range.through(), AdjustedPosition.start(),
                    selectionGuard(sync));
            if (!selections.current(sync)) {
                throw new java.util.concurrent.CancellationException();
            }
            var receivedAt = clock.instant();
            history.saveDates(request.stockCode(), interval, pending.adjustmentBaseDate,
                    range.from(), range.through(), page, receivedAt, pending.sourceGeneration);
            var fresh = bars(page.rows(), interval, from);
            if (!fresh.isEmpty()) {
                checkedAt = receivedAt;
            }
            fresh.forEach(bar -> merged.put(bar.startDate(), bar));
            if (page.exhausted()) {
                exhausted = true;
                break;
            }
        }
        var page = merged.descendingMap().values().stream().limit(192)
                .sorted(Comparator.comparing(Bar::startDate)).toList();
        return new DatedResult(page, checkedAt, exhausted);
    }

    private record DatedResult(List<Bar> bars, Instant checkedAt, boolean exhausted) {}

    private boolean showStoredIntraday(Pending pending, LocalDate from, LocalDate date) {
        var sync = pending.sync;
        var request = sync.request();
        var now = clock.instant();
        history.seedIntraday(request.stockCode(), request.interval(), date, now);
        var shared = history.usesSharedIntraday(request.interval());
        var cached = shared
                ? history.intraday(request.stockCode(), request.interval(), date,
                        history.intradayCutoff(request.interval()), now)
                : history.dateWindow(request.stockCode(), request.interval(), date, from, date);
        if (cached.rows().isEmpty()) {
            return false;
        }
        var checked = observed(cached, now);
        boolean verifiedAfterClose;
        if (shared) {
            var first = cached.rows().get(Math.min(191, cached.rows().size() - 1)).start();
            var latest = cached.rows().get(0).start();
            verifiedAfterClose = !calendar.open(now)
                    && calendar.latestClosedSession(now).filter(close -> !checked.isBefore(close.plusSeconds(60))
                            && latest.atZone(KrxTradingCalendar.KST).toLocalDate()
                                    .equals(close.atZone(KrxTradingCalendar.KST).toLocalDate())).isPresent()
                    && StockChartCoverage.missing(first, latest.plusSeconds(1), cached.coverage()).isEmpty();
        } else {
            verifiedAfterClose = calendar.periodClose(date, request.interval())
                    .filter(close -> !checked.isBefore(close.plusSeconds(60))).isPresent();
        }
        synchronized (pending) {
            if (!selections.current(sync)) {
                return true;
            }
            publish(pending, storedBars(cached, request.interval()), checked, null);
            if (verifiedAfterClose) {
                pending.schedule.finish(now, true);
            }
        }
        return verifiedAfterClose;
    }

    private void applyStoredTicks(Pending pending, StockChartHistoryRepository.Window stored, Instant now) {
        synchronized (pending) {
            if (!selections.selected(pending.sync)) {
                return;
            }
            pending.rest = storedBars(stored, Interval.SECOND);
            pending.restTime = pending.rest.isEmpty() ? null : pending.rest.get(pending.rest.size() - 1).time();
            if (pending.restTime != null) {
                pending.ticks.headMap(pending.restTime, true).clear();
            }
            var bars = withTicks(pending, now);
            if (!pending.failed && bars.equals(pending.last)) {
                return;
            }
            long revision = pending.revision + 1;
            var metadata = new java.util.LinkedHashMap<String, Object>();
            if (!bars.isEmpty()) {
                var first = bars.get(0).time();
                if (pending.timeBefore == null && pending.revision == 0
                        && first.isAfter(pending.retentionFrom)) {
                    pending.timeBefore = first;
                }
                if (pending.timeBefore != null) {
                    metadata.put("nextBeforeTime", pending.timeBefore.toString());
                }
            }
            if (publisher.publishSnapshot(pending.sync, "stock-detail-chart", bars, revision,
                    observed(stored, now), metadata, Map.of(), latestSnapshotGuard(pending, bars, revision))) {
                pending.last = bars;
                pending.revision = revision;
                pending.failed = false;
                if (pending.sync.request().interval() == Interval.SECOND) {
                    announceGaps(pending, stored, bars);
                }
            }
        }
    }

    private void announceGaps(Pending pending, StockChartHistoryRepository.Window stored, List<Bar> bars) {
        var confirmed = bars.stream().filter(bar -> "FINAL".equals(bar.status())).toList();
        if (confirmed.size() < 2) {
            return;
        }
        for (var gap : StockChartCoverage.missing(confirmed.get(0).time(),
                confirmed.get(confirmed.size() - 1).time().plusSeconds(1), stored.coverage())) {
            String id = pending.gaps.add(gap);
            if (id != null) {
                availability(pending, id, gap, "FILLING_GAP");
            }
        }
    }

    private void availability(Pending pending, String id, StockChartCoverage.Range gap, String reason) {
        selections.send(pending.sync, "stock-detail-chart-availability", Map.of("operation", "GAP_FILL",
                "operationId", id, "gapId", id, "from", gap.from().toString(), "through", gap.through().toString(),
                "reason", reason));
    }

    private boolean validHistoryWindow(Pending pending, Instant retentionFrom, Instant before, String gapId,
            Map<String, Object> correlation, java.util.concurrent.atomic.AtomicBoolean notified) {
        var window = history.window();
        if (window.isPresent() && window.orElseThrow().retentionFrom().equals(retentionFrom)) {
            return true;
        }
        if (notified.compareAndSet(false, true)) {
            if (window.isEmpty()) {
                selections.send(pending.sync, "stock-detail-history-error", correlation);
            } else {
                try {
                    executeChart(pending.sync, () -> tickHistoryPage(pending, before, gapId, correlation, false, null));
                } catch (RejectedExecutionException failure) {
                    selections.send(pending.sync, "stock-detail-history-error", correlation);
                }
            }
        }
        return false;
    }

    private boolean withinWindow(List<Bar> bars) {
        return history.window().map(window -> bars.stream()
                .allMatch(bar -> !bar.time().isBefore(window.retentionFrom()))).orElse(false);
    }

    private List<Bar> storedBars(StockChartHistoryRepository.Window stored, Interval interval) {
        return stored.rows().stream().limit(192).sorted(Comparator.comparing(StockChartBar::start)).map(row -> {
            var start = row.start().atZone(KrxTradingCalendar.KST).toLocalDate();
            return new Bar(start, calendar.end(start, interval), row.open().stripTrailingZeros(),
                    row.high().stripTrailingZeros(), row.low().stripTrailingZeros(), row.close().stripTrailingZeros(),
                    row.volume(), "FINAL", interval.intraday() ? row.start() : null);
        }).toList();
    }

    private Instant observed(StockChartHistoryRepository.Window stored, Instant fallback) {
        return stored.rows().stream().map(StockChartBar::checkedAt).max(Instant::compareTo).orElse(fallback);
    }

    private boolean changedOlderPrices(Pending pending, List<Bar> fresh) {
        var previous = pending.last;
        if (previous == null) {
            return false;
        }
        var finalized = new java.util.HashMap<String, Bar>();
        LocalDate activeStart = calendar.start(pending.adjustmentBaseDate, pending.sync.request().interval());
        for (Bar bar : previous) {
            if (bar.startDate().isBefore(activeStart) && "FINAL".equals(bar.status())) {
                finalized.put(bar.key(), bar);
            }
        }
        for (Bar bar : fresh) {
            var old = finalized.get(bar.key());
            if (old != null && (!old.open().equals(bar.open()) || !old.high().equals(bar.high())
                    || !old.low().equals(bar.low()) || !old.close().equals(bar.close()))) {
                return true;
            }
        }
        return false;
    }

    private List<Bar> bars(List<StockChartGateway.Row> rows, Interval interval, LocalDate from) {
        Instant checkedAt = clock.instant();
        var mapped = new TreeMap<String, Bar>();
        for (var row : rows) {
            LocalDate start = calendar.start(row.date(), interval);
            LocalDate end = calendar.end(start, interval);
            if (!end.isBefore(from)) {
                Instant time = row.time() == null ? null : row.time().atZone(KrxTradingCalendar.KST).toInstant();
                String status = time == null ? calendar.status(row.date(), interval, checkedAt)
                        : intradayStatus(time, interval, checkedAt);
                var bar = new Bar(start, end, row.open().stripTrailingZeros(), row.high().stripTrailingZeros(),
                        row.low().stripTrailingZeros(), row.close().stripTrailingZeros(), row.volume(), status, time);
                mapped.put(bar.key(), bar);
            }
        }
        return List.copyOf(mapped.values());
    }

    private String intradayStatus(Instant time, Interval interval,
            Instant checkedAt) {
        long seconds = switch (interval) {
            case MINUTE -> 60;
            case HOUR -> 3600;
            default -> 1;
        };
        return calendar.open(checkedAt) && checkedAt.isBefore(time.plusSeconds(seconds)) ? "IN_PROGRESS" : "FINAL";
    }

    public String contextTickHistory(Identity identity, UUID epoch, long version, long syncVersion, Instant before) {
        if (identity == null) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
        Pending pending = charts.get(identity.memberId());
        selections.requireHistory(identity, pending == null ? null : pending.sync, epoch, version);
        if (pending.sync.request().interval().tickBased()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return tickHistory(identity, epoch, version, syncVersion, before, null, null);
    }

    public String tickHistory(Identity identity, UUID epoch, long version, long syncVersion, Instant before, String gapId,
            Instant gapBefore) {
        if (identity == null) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
        var pending = charts.get(identity.memberId());
        selections.requireHistory(identity, pending == null ? null : pending.sync, epoch, version);
        var currentTrace = StockChartTrace.current();
        var acceptedTrace = currentTrace == null ? pending.sync.traceId() : currentTrace;
        PublishedIntradayPage issued;
        synchronized (pending) {
            issued = gapId == null && syncVersion == pending.sync.version()
                    ? pending.publishedIntradayPages.get(before) : null;
        }
        ReplayRows replay = issued == null ? null : readIntradayReplay(pending, before, issued);
        if (issued != null) {
            if (replay == null) {
                throw new BusinessException(ErrorCode.STOCK_DETAIL_SELECTION_CONFLICT);
            }
            selections.requireHistory(identity, pending.sync, epoch, version);
        }
        synchronized (pending) {
            if (!stored() || !pending.sync.request().interval().intraday()
                    || gapId != null && !usesStoredTicks(pending)
                    || syncVersion != pending.sync.version()
                    || gapId != null && !pending.gaps.accepts(gapId, gapBefore)
                    || gapId == null && (before == null || issued != pending.publishedIntradayPages.get(before)
                    || !before.equals(pending.timeBefore) && !pending.publishedIntradayPages.containsKey(before))) {
                throw new BusinessException(ErrorCode.STOCK_DETAIL_SELECTION_CONFLICT);
            }
            var position = gapId == null ? before.toString() : gapId + "/" + gapBefore;
            if (pending.timeRequest != null) {
                if (pending.timeRequest.equals(position)) {
                    return pending.timeRequestTrace;
                }
                throw new BusinessException(ErrorCode.STOCK_DETAIL_SELECTION_CONFLICT);
            }
            pending.timeRequest = position;
            pending.timeRequestTrace = acceptedTrace;
        }
        Map<String, Object> correlation = gapId == null ? Map.of("beforeTime", before.toString())
                : gapBefore == null ? Map.of("gapId", gapId) : Map.of("gapId", gapId, "gapBefore", gapBefore.toString());
        Instant cursor = gapId == null ? before : gapBefore;
        try {
            long queuedAt = System.nanoTime();
            executeChart(acceptedTrace, () -> {
                metrics.phase("history_executor_queue", queuedAt);
                long startedAt = System.nanoTime();
                try {
                    tickHistoryPage(pending, cursor, gapId, correlation, true, replay);
                } finally {
                    StockChartTrace.phase("history_worker", startedAt);
                }
            });
        } catch (RejectedExecutionException failure) {
            synchronized (pending) {
                pending.timeRequest = null;
                pending.timeRequestTrace = null;
            }
            selections.send(pending.sync, "stock-detail-history-error", correlation);
        }
        return acceptedTrace;
    }

    private void tickHistoryPage(Pending pending, Instant before, String gapId, Map<String, Object> correlation,
            boolean admitted, ReplayRows replay) {
        var sync = pending.sync;
        var interval = sync.request().interval();
        var basis = interval.tickBased() ? null : pending.intradayBasis;
        try {
            if (!selections.current(sync)) {
                return;
            }
            StockChartCoverage.Range gap;
            synchronized (pending) {
                gap = gapId == null ? null : pending.gaps.range(gapId);
            }
            if (gapId != null && gap == null) {
                selections.send(sync, "stock-detail-history-error", correlation);
                return;
            }
            Instant cutoff = history.intradayCutoff(interval);
            PublishedIntradayPage previous;
            synchronized (pending) {
                previous = gapId == null ? pending.publishedIntradayPages.get(before) : null;
            }
            if (previous != null) {
                replayIntradayPage(pending, before, correlation, previous, replay);
                return;
            }
            if (cutoff.equals(Instant.MAX)) {
                invalidateHistoryPage(sync, correlation);
                return;
            }
            String retentionReason = calendar.intradayBoundaryKnown(interval, clock.instant())
                    ? "RETENTION_BOUNDARY" : "CALENDAR_UNVERIFIED";
            Instant upper = gap == null || before != null ? before : gap.through();
            Instant lower = gap == null || gap.from().isBefore(cutoff) ? cutoff : gap.from();
            var result = new java.util.LinkedHashMap<>(correlation);
            List<Bar> rows = List.of();
            Instant pageFrom = before;
            StockChartHistoryRepository.Window servedWindow = null;
            long generation;
            Instant checked = clock.instant();
            if (!lower.isBefore(upper)) {
                generation = gapId == null ? history.version(sync.request().stockCode(), interval, basis).generation() : 0;
                result.put(gap == null ? "endReason" : "gapResult", gap == null ? retentionReason : "OUTSIDE_RETENTION");
            } else {
                var code = sync.request().stockCode();
                long reading = System.nanoTime();
                var snapshot = history.intradayPage(code, interval, basis, lower, upper);
                var window = snapshot.window();
                metrics.phase("history_read", reading);
                var target = window.rows().size() >= 192 ? window.rows().get(191).start() : lower;
                var missing = StockChartCoverage.missing(target, upper, window.coverage());
                var contiguousStart = StockChartCoverage.coveredSuffixStart(lower, upper, window.coverage());
                boolean canReturnCachedPage = gapId == null && contiguousStart.isBefore(upper);
                boolean exhausted = gapId != null && pending.gaps.exhausted(gapId);
                if (!canReturnCachedPage && !missing.isEmpty() && !exhausted) {
                    var fill = missing.get(missing.size() - 1);
                    var position = gapId == null ? pending.tickPositions.get(fill.through())
                            : pending.gaps.position(gapId, before);
                    var response = history.fillIntraday(sync.memberId(), code, interval, basis, fill.from(), fill.through(),
                            position, gapId == null, selectionGuard(sync));
                    exhausted = response.exhausted();
                    if (gapId != null && exhausted) {
                        pending.gaps.markExhausted(gapId);
                    }
                    if (gapId != null) {
                        pending.gaps.position(gapId, before, response.continuation());
                    } else {
                        pending.tickPositions.remove(fill.through());
                        if (response.next() != null) {
                            var positionBoundary = response.coverage() == null ? fill.through() : response.coverage().from();
                            pending.tickPositions.put(positionBoundary, response.continuation());
                        }
                    }
                    snapshot = history.intradayPage(code, interval, basis, lower, upper);
                    window = snapshot.window();
                    target = window.rows().size() >= 192 ? window.rows().get(191).start() : lower;
                    contiguousStart = StockChartCoverage.coveredSuffixStart(lower, upper, window.coverage());
                    if (!exhausted && (gapId != null
                            ? !StockChartCoverage.missing(target, upper, window.coverage()).isEmpty()
                            : !contiguousStart.isBefore(upper))) {
                        selections.send(sync, "stock-detail-history-error", correlation);
                        return;
                    }
                }
                boolean unresolvedOlderRows = false;
                if (gapId == null) {
                    var verifiedFrom = contiguousStart;
                    unresolvedOlderRows = window.rows().stream().anyMatch(row -> row.start().isBefore(verifiedFrom));
                    if (exhausted && unresolvedOlderRows && !verifiedFrom.isBefore(upper)) {
                        var error = new java.util.LinkedHashMap<>(correlation);
                        error.put("reason", "SOURCE_GAP");
                        selections.send(sync, "stock-detail-history-error", error);
                        return;
                    }
                    window = new StockChartHistoryRepository.Window(
                            window.rows().stream().filter(row -> !row.start().isBefore(verifiedFrom)).toList(),
                            window.coverage());
                }
                rows = storedBars(window, interval);
                // 연속 확인한 무거래 구간도 이번 페이지에 포함하되, 잘린 봉은 다음 페이지에 남긴다.
                if (gap == null) {
                    pageFrom = window.rows().size() > rows.size() ? rows.get(0).time() : contiguousStart;
                }
                // 정정과 교차해도 발행 기록에는 실제로 읽은 봉의 세대를 남긴다.
                generation = snapshot.version().generation();
                servedWindow = window;
                checked = observed(window, checked);
                if (gap != null) {
                    if (window.rows().size() > 192 || !exhausted && !rows.isEmpty()
                            && !StockChartCoverage.missing(lower, rows.get(0).time(), window.coverage()).isEmpty()) {
                        result.put("gapNextBefore", rows.get(0).time().toString());
                    } else {
                        result.put("gapResult", exhausted && !StockChartCoverage.missing(lower, gap.through(),
                                history.intraday(code, interval, basis, lower, gap.through()).coverage()).isEmpty()
                                ? "SOURCE_GAP" : "RESOLVED");
                    }
                } else if (pageFrom.isAfter(lower) && pageFrom.isBefore(upper)
                        && (!exhausted || unresolvedOlderRows || window.rows().size() > rows.size())) {
                    result.put("nextBeforeTime", pageFrom.toString());
                } else {
                    result.put("endReason", exhausted ? "SOURCE_EXHAUSTED" : retentionReason);
                }
            }
            synchronized (pending) {
                if (!selections.current(sync)) {
                    return;
                }
                var page = rows;
                var gapNext = (String) result.get("gapNextBefore");
                if (gapNext != null) {
                    pending.gaps.issue(gapId, Instant.parse(gapNext));
                }
                var notified = new java.util.concurrent.atomic.AtomicBoolean();
                if (!publisher.publishSnapshot(sync, "stock-detail-history", page, 0, checked, result, correlation,
                        () -> interval.tickBased()
                                ? validHistoryWindow(pending, cutoff, before, gapId, correlation, notified)
                                : currentIntradayPage(pending, interval, basis, cutoff, generation, correlation, notified))) {
                    selections.send(sync, "stock-detail-history-error", correlation);
                    return;
                }
                if (gap == null) {
                    pending.publishedIntradayPages.put(before, new PublishedIntradayPage(pageFrom, generation, page.size(),
                            pageFingerprint(page), checked, Map.copyOf(result)));
                    if (pending.publishedIntradayPages.size() > 256) {
                        pending.publishedIntradayPages.remove(pending.publishedIntradayPages.keySet().iterator().next());
                    }
                    var next = (String) result.get("nextBeforeTime");
                    pending.timeBefore = next == null ? null : Instant.parse(next);
                    pending.tickPositions.keySet().removeIf(cursor -> pending.timeBefore == null
                            || cursor.isAfter(pending.timeBefore));
                    if (interval.tickBased() && servedWindow != null && withinWindow(page)) {
                        announceGaps(pending, servedWindow, page);
                    }
                } else if (result.containsKey("gapResult")) {
                    String outcome = (String) result.get("gapResult");
                    pending.gaps.complete(gapId, clock.instant());
                    availability(pending, gapId, gap, "RESOLVED".equals(outcome) ? "READY" : outcome);
                }
            }
        } catch (java.util.concurrent.CancellationException ignored) {
            // 다른 선택의 응답은 버린다.
        } catch (RuntimeException failure) {
            selections.send(sync, "stock-detail-history-error", correlation);
        } finally {
            if (admitted) {
                synchronized (pending) {
                    pending.timeRequest = null;
                    pending.timeRequestTrace = null;
                }
            }
        }
    }

    public void retryCorrection(Identity identity, UUID epoch, long version, long syncVersion) {
        if (identity == null) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
        var pending = charts.get(identity.memberId());
        selections.requireHistory(identity, pending == null ? null : pending.sync, epoch, version);
        if (pending.sync.version() != syncVersion || !stored() || pending.adjustmentBaseDate == null) {
            throw new BusinessException(ErrorCode.STOCK_DETAIL_SELECTION_CONFLICT);
        }
        var request = pending.sync.request();
        history.retryCorrection(request.stockCode(), request.interval(), pending.adjustmentBaseDate);
    }

    private ReplayRows readIntradayReplay(Pending pending, Instant before, PublishedIntradayPage previous) {
        var request = pending.sync.request();
        var interval = request.interval();
        var basis = interval.tickBased() ? null : pending.intradayBasis;
        var code = request.stockCode();
        var cutoff = history.intradayCutoff(interval);
        if (before.isBefore(cutoff) || previous.oldest().isBefore(cutoff)) {
            return null;
        }
        var snapshot = history.replayWindow(code, interval, basis, previous.oldest(), before);
        return checkedReplay(snapshot, interval, previous.oldest(), before,
                previous.generation(), previous.barCount(), previous.fingerprint());
    }

    private void replayIntradayPage(Pending pending, Instant before, Map<String, Object> correlation,
            PublishedIntradayPage previous, ReplayRows replay) {
        publishReplay(pending, correlation, previous.checkedAt(), previous.metadata(), replay,
                () -> !previous.oldest().isBefore(history.intradayCutoff(pending.sync.request().interval())),
                () -> readIntradayReplay(pending, before, previous));
    }

    private void invalidateHistoryPage(Sync sync, Map<String, Object> correlation) {
        var details = new java.util.LinkedHashMap<>(correlation);
        details.put("reason", "PAGE_INVALIDATED");
        selections.send(sync, "stock-detail-history-error", details);
    }

    private boolean currentIntradayPage(Pending pending, Interval interval, LocalDate basis, Instant cutoff,
            long generation, Map<String, Object> correlation, java.util.concurrent.atomic.AtomicBoolean notified) {
        // 큐 등록과 실제 쓰기 각각에서 send가 회원·연결을 검사한 직후 호출한다.
        if (cutoff.equals(history.intradayCutoff(interval)) && java.util.Objects.equals(basis, pending.intradayBasis)
                && generation == history.version(pending.sync.request().stockCode(), interval, basis).generation()) {
            return true;
        }
        if (notified.compareAndSet(false, true)) {
            invalidateHistoryPage(pending.sync, correlation);
        }
        return false;
    }

    private String pageFingerprint(List<Bar> page) {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            for (var bar : page) {
                digest.update(bar.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                digest.update((byte) '\n');
            }
            return java.util.HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 unavailable", failure);
        }
    }

    private record PublishedIntradayPage(Instant oldest, long generation, int barCount, String fingerprint,
            Instant checkedAt, Map<String, Object> metadata) {}

    public String history(Identity identity, UUID epoch, long version, long syncVersion, LocalDate before) {
        return admitDatedHistory(identity, epoch, version, syncVersion, before, DISPLAY_PAGE_MONTHS);
    }

    public String contextHistory(Identity identity, UUID epoch, long version, long syncVersion, LocalDate before) {
        if (identity == null) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
        Pending pending = charts.get(identity.memberId());
        selections.requireHistory(identity, pending == null ? null : pending.sync, epoch, version);
        StockDetailSelectionRequest request = pending.sync.request();
        if (request.startDate() == null) {
            return admitDatedHistory(identity, epoch, version, syncVersion, before, contextPageMonths(request.interval()));
        }
        return admitSelectionContext(pending, syncVersion, before);
    }

    private String admitDatedHistory(Identity identity, UUID epoch, long version, long syncVersion, LocalDate before,
            int pageMonths) {
        if (identity == null) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
        var pending = charts.get(identity.memberId());
        selections.requireHistory(identity, pending == null ? null : pending.sync, epoch, version);
        var currentTrace = StockChartTrace.current();
        var acceptedTrace = currentTrace == null ? pending.sync.traceId() : currentTrace;
        PublishedDatePage issued;
        synchronized (pending) {
            issued = stored() && syncVersion == pending.sync.version() ? pending.publishedDates.get(before) : null;
        }
        ReplayRows replay = issued == null ? null : readDateReplay(pending, before, issued);
        if (issued != null) {
            if (replay == null) {
                throw new BusinessException(ErrorCode.STOCK_DETAIL_SELECTION_CONFLICT);
            }
            selections.requireHistory(identity, pending.sync, epoch, version);
        }
        synchronized (pending) {
            if (syncVersion != pending.sync.version() || before == null
                    || stored() && issued != pending.publishedDates.get(before)
                    || !before.equals(pending.historyBefore) && !(stored()
                            ? pending.publishedDates.containsKey(before) : before.equals(pending.previousHistoryBefore))) {
                throw new BusinessException(ErrorCode.STOCK_DETAIL_SELECTION_CONFLICT);
            }
            if (pending.dateRequest != null) {
                if (pending.dateRequest.equals(before)) {
                    return pending.dateRequestTrace;
                }
                throw new BusinessException(ErrorCode.STOCK_DETAIL_SELECTION_CONFLICT);
            }
            pending.dateRequest = before;
            pending.dateRequestTrace = acceptedTrace;
        }
        try {
            long queuedAt = System.nanoTime();
            executeChart(acceptedTrace, () -> {
                metrics.phase("history_executor_queue", queuedAt);
                long startedAt = System.nanoTime();
                try {
                    historyPage(pending, before, replay, pageMonths);
                } finally {
                    StockChartTrace.phase("history_worker", startedAt);
                }
            });
        } catch (RejectedExecutionException failure) {
            historyFailed(pending, before);
        }
        return acceptedTrace;
    }

    private void historyPage(Pending pending, LocalDate before, ReplayRows replay, int pageMonths) {
        var sync = pending.sync;
        try {
            if (!selections.current(sync)) {
                return;
            }
            var interval = sync.request().interval();
            if (stored()) {
                PublishedDatePage previous;
                synchronized (pending) {
                    previous = pending.publishedDates.get(before);
                }
                if (previous != null) {
                    var validated = replay == null ? readDateReplay(pending, before, previous) : replay;
                    if (validated == null) {
                        invalidateHistoryPage(sync, Map.of("before", before.toString()));
                    } else {
                        replayDatePage(pending, before, previous, validated);
                    }
                    return;
                }
            }
            LocalDate from = calendar.start(before.minusMonths(pageMonths), interval);
            var request = sync.request();
            LocalDate selectedStart = request.startDate() == null ? pending.adjustmentBaseDate.minusMonths(request.rangeMonths()) : request.startDate();
            LocalDate requestedFrom = calendar.start(selectedStart, interval);
            if (requestedFrom.isBefore(before) && requestedFrom.isAfter(from)) {
                from = requestedFrom;
            }
            boolean more = request.startDate() == null || from.isAfter(requestedFrom);
            if (stored()) {
                storedHistoryPage(pending, before, from, more, pageMonths);
                return;
            }
            var position = before.equals(pending.previousHistoryBefore)
                    ? pending.previousHistoryPosition : pending.historyPosition;
            var window = gateway.adjustedPage(sync.memberId(), request.stockCode(), interval,
                    pending.adjustmentBaseDate, from, before.minusDays(1), position,
                    selectionGuard(sync));
            var page = bars(window.rows(), interval, from);
            LocalDate next = window.next().isPresent() && (request.startDate() == null || from.isAfter(requestedFrom))
                    ? from : null;
            synchronized (pending) {
                if (!selections.current(sync)) {
                    return;
                }
                if (page.size() > 192 || !publisher.snapshot(sync, page, 0, clock.instant(), before, next,
                        datedHistoryGuard(pending, page, before, pageMonths))) {
                    historyFailed(pending, before);
                    return;
                }
                pending.previousHistoryBefore = before;
                pending.previousHistoryPosition = position;
                pending.historyBefore = next;
                pending.historyPosition = next == null ? null : window.next().orElseThrow();
                if (next == null && request.startDate() != null && window.next().isPresent()) {
                    rememberContextCursor(pending, from, window.next());
                }
            }
        } catch (StockChartGateway.StaleAdjustedPosition failure) {
            synchronized (pending) {
                pending.historyPosition = AdjustedPosition.start();
                historyFailed(pending, before);
            }
        } catch (java.util.concurrent.CancellationException ignored) {
            // 이미 다른 선택으로 이동했다.
        } catch (RuntimeException failure) {
            historyFailed(pending, before);
        } finally {
            synchronized (pending) {
                pending.dateRequest = null;
                pending.dateRequestTrace = null;
            }
        }
    }

    private void storedHistoryPage(Pending pending, LocalDate before, LocalDate from, boolean more, int pageMonths) {
        var sync = pending.sync;
        var request = sync.request();
        var interval = request.interval();
        var through = before.minusDays(1);
        var cached = history.dateWindow(request.stockCode(), interval, pending.adjustmentBaseDate, from, through);
        var missing = history.missingDates(cached, interval, from, through);
        if (!cached.rows().isEmpty() && !missing.isEmpty() && pending.correction == null) {
            var partial = storedBars(cached, interval);
            var correlation = Map.<String, Object>of("before", before.toString());
            var metadata = Map.<String, Object>of("before", before.toString(), "partial", true);
            if (!publisher.publishSnapshot(sync, "stock-detail-history", partial, 0, observed(cached, clock.instant()),
                    metadata, correlation, datedHistoryGuard(pending, partial, before, pageMonths))) {
                historyFailed(pending, before);
                return;
            }
        }
        var result = fillDates(pending, cached, missing, interval, from);
        synchronized (pending) {
            if (!selections.current(sync)) {
                return;
            }
            if (pending.correction != null && result.bars().isEmpty()) {
                historyFailed(pending, before);
                return;
            }
            var next = datedNext(pending, from, more, result);
            if (!publisher.snapshot(sync, result.bars(), 0, result.checkedAt(), before, next,
                    datedHistoryGuard(pending, result.bars(), before, pageMonths))) {
                historyFailed(pending, before);
                return;
            }
            if (!more) {
                rememberContextCursor(pending, from, Optional.empty());
            }
            long generation = history.version(request.stockCode(), interval, pending.adjustmentBaseDate).generation();
            pending.publishedDates.put(before, new PublishedDatePage(from, next, generation,
                    result.bars().size(), pageFingerprint(result.bars()), result.checkedAt()));
            if (pending.publishedDates.size() > 256) {
                pending.publishedDates.remove(pending.publishedDates.keySet().iterator().next());
            }
            pending.historyBefore = next;
        }
    }

    private ReplayRows readDateReplay(Pending pending, LocalDate before, PublishedDatePage previous) {
        var request = pending.sync.request();
        var interval = request.interval();
        var code = request.stockCode();
        var basis = pending.adjustmentBaseDate;
        var from = previous.from().atStartOfDay(KrxTradingCalendar.KST).toInstant();
        var through = before.atStartOfDay(KrxTradingCalendar.KST).toInstant();
        var snapshot = history.replayWindow(code, interval, basis, from, through);
        return checkedReplay(snapshot, interval, from, through,
                previous.generation(), previous.barCount(), previous.fingerprint());
    }

    private ReplayRows checkedReplay(StockChartHistoryRepository.VersionedWindow snapshot, Interval interval,
            Instant from, Instant through, long generation, int barCount, String fingerprint) {
        var version = snapshot.version();
        var correction = version.correction();
        if (version.generation() != generation || correction != null && from.isBefore(through)
                && correction.from().isBefore(through) && from.isBefore(correction.through())) {
            return null;
        }
        var rows = storedBars(snapshot.window(), interval);
        if (rows.size() != barCount || !pageFingerprint(rows).equals(fingerprint)) {
            return null;
        }
        return new ReplayRows(rows, version);
    }

    private void replayDatePage(Pending pending, LocalDate before, PublishedDatePage previous, ReplayRows replay) {
        var correlation = Map.<String, Object>of("before", before.toString());
        var metadata = new java.util.LinkedHashMap<String, Object>(correlation);
        if (previous.next() != null) {
            metadata.put("nextBefore", previous.next().toString());
        }
        publishReplay(pending, correlation, previous.checkedAt(), metadata, replay, () -> true,
                () -> readDateReplay(pending, before, previous));
    }

    private void publishReplay(Pending pending, Map<String, Object> correlation, Instant checkedAt,
            Map<String, Object> metadata, ReplayRows replay, java.util.function.BooleanSupplier withinRetention,
            java.util.function.Supplier<ReplayRows> recheck) {
        var sync = pending.sync;
        var request = sync.request();
        var interval = request.interval();
        var basis = interval.intraday() ? pending.intradayBasis : pending.adjustmentBaseDate;
        var verified = new java.util.concurrent.atomic.AtomicReference<>(replay.version());
        var invalidated = new java.util.concurrent.atomic.AtomicBoolean();
        if (!publisher.publishSnapshot(sync, "stock-detail-history", replay.rows(), 0, checkedAt, metadata,
                correlation, () -> {
                    if (invalidated.get()) {
                        return false;
                    }
                    if (withinRetention.getAsBoolean()) {
                        if (history.version(request.stockCode(), interval, basis).equals(verified.get())) {
                            return true;
                        }
                        var refreshed = recheck.get();
                        if (refreshed != null && withinRetention.getAsBoolean()) {
                            verified.set(refreshed.version());
                            return true;
                        }
                    }
                    if (invalidated.compareAndSet(false, true)) {
                        invalidateHistoryPage(sync, correlation);
                    }
                    return false;
                }) && invalidated.compareAndSet(false, true)) {
            invalidateHistoryPage(sync, correlation);
        }
    }

    private record PublishedDatePage(LocalDate from, LocalDate next, long generation, int barCount,
            String fingerprint, Instant checkedAt) {}

    private record ReplayRows(List<Bar> rows, StockChartHistoryRepository.Version version) {}

    private java.util.function.BooleanSupplier datedHistoryGuard(Pending pending, List<Bar> bars, LocalDate before,
            int pageMonths) {
        var valid = publishGuard(pending, bars);
        var notified = new java.util.concurrent.atomic.AtomicBoolean();
        return () -> {
            if (valid.getAsBoolean()) {
                return true;
            }
            if (notified.compareAndSet(false, true)) {
                try {
                    executeChart(pending.sync, () -> {
                        var sync = pending.sync;
                        if (!selections.current(sync)) {
                            return;
                        }
                        var request = sync.request();
                        var state = history.version(request.stockCode(), request.interval(), pending.adjustmentBaseDate);
                        if (state.generation() != pending.sourceGeneration && pending.sourceGeneration != 0) {
                            selections.restart(sync);
                            return;
                        }
                        pending.nextCorrectionCheck = Instant.EPOCH;
                        checkCorrection(pending, clock.instant());
                        historyPage(pending, before, null, pageMonths);
                    });
                } catch (RejectedExecutionException failure) {
                    historyFailed(pending, before);
                }
            }
            return false;
        };
    }

    private java.util.function.BooleanSupplier latestSnapshotGuard(Pending pending, List<Bar> bars, long revision) {
        var valid = publishGuard(pending, bars);
        var retention = usesStoredTicks(pending) ? pending.retentionFrom : null;
        var replayed = new java.util.concurrent.atomic.AtomicBoolean();
        return () -> {
            var currentWindow = retention == null ? Optional.<KrxTradingCalendar.ChartWindow>empty() : history.window();
            if (valid.getAsBoolean() && (retention == null
                    || currentWindow.filter(window -> retention.equals(window.retentionFrom())).isPresent())) {
                return true;
            }
            boolean canReplay = retention != null ? currentWindow.isPresent() : !pending.dateCompletionAdmitted;
            if (canReplay && replayed.compareAndSet(false, true)) {
                try {
                    executeChart(pending.sync, () -> rebuildLatestSnapshot(pending, revision));
                } catch (RejectedExecutionException ignored) {
                    // 다음 차트 갱신이 현재 범위의 스냅샷을 발행한다.
                }
            }
            return false;
        };
    }

    private void rebuildLatestSnapshot(Pending pending, long revision) {
        synchronized (pending) {
            if (!selections.current(pending.sync) || pending.revision > revision) {
                return;
            }
            var now = clock.instant();
            if (usesStoredTicks(pending)) {
                publishWindow(pending, now);
                var before = now.truncatedTo(ChronoUnit.SECONDS);
                pending.failed = true;
                applyStoredTicks(pending, history.seconds(pending.sync.request().stockCode(), history.cutoff(), before), now);
                return;
            }
            if (pending.dateCompletionAdmitted) {
                return;
            }
            pending.nextCorrectionCheck = Instant.EPOCH;
            checkCorrection(pending, now);
            if (!selections.current(pending.sync)) {
                return;
            }
            pending.failed = true;
        }
        var request = pending.sync.request();
        var through = pending.adjustmentBaseDate;
        var defaultStart = through.minusMonths(request.startDate() == null ? Math.min(request.rangeMonths(), 6) : 6);
        var requested = request.startDate() != null && request.startDate().isAfter(defaultStart) ? request.startDate() : defaultStart;
        loadStoredDates(pending, calendar.start(requested, request.interval()), through);
    }

    private java.util.function.BooleanSupplier publishGuard(Pending pending, List<Bar> bars) {
        if (usesStoredTicks(pending)) {
            return () -> withinWindow(bars);
        }
        if (!stored() || pending.adjustmentBaseDate == null) {
            return () -> true;
        }
        var request = pending.sync.request();
        long generation = pending.sourceGeneration;
        return () -> {
            var state = history.version(request.stockCode(), request.interval(), pending.adjustmentBaseDate);
            if (state.generation() != generation && !(generation == 0 && state.generation() == 1)) {
                return false;
            }
            var correction = state.correction();
            return correction == null || bars.stream().noneMatch(bar -> {
                var start = bar.startDate().atStartOfDay(KrxTradingCalendar.KST).toInstant();
                return !start.isBefore(correction.from()) && start.isBefore(correction.through());
            });
        };
    }

    // 지표가 표시 첫 봉부터 값을 내도록 MA120 계산에 필요한 이전 봉 119개 이상을 한 번에 받는 구간이다.
    private static int contextPageMonths(Interval interval) {
        return switch (interval) {
            case WEEK -> 30;
            case MONTH -> 120;
            default -> 7;
        };
    }

    // 지정 기간은 시작일에서 표시 이력을 끝내므로, 지표 계산용 조회가 이어갈 위치를 표시 커서와 따로 둔다.
    private void rememberContextCursor(Pending pending, LocalDate before, Optional<AdjustedPosition> position) {
        synchronized (pending) {
            pending.contextBefore = before;
            pending.contextPosition = position.orElse(AdjustedPosition.start());
        }
    }

    private String admitSelectionContext(Pending pending, long syncVersion, LocalDate before) {
        String currentTrace = StockChartTrace.current();
        String acceptedTrace = currentTrace == null ? pending.sync.traceId() : currentTrace;
        synchronized (pending) {
            if (!continuesContext(pending, syncVersion, before)) {
                throw new BusinessException(ErrorCode.STOCK_DETAIL_SELECTION_CONFLICT);
            }
            if (pending.dateRequest != null) {
                if (pending.dateRequest.equals(before)) {
                    return pending.dateRequestTrace;
                }
                throw new BusinessException(ErrorCode.STOCK_DETAIL_SELECTION_CONFLICT);
            }
            pending.dateRequest = before;
            pending.dateRequestTrace = acceptedTrace;
        }
        try {
            executeChart(acceptedTrace, () -> selectionContextPage(pending, before));
        } catch (RejectedExecutionException failure) {
            historyFailed(pending, before);
        }
        return acceptedTrace;
    }

    private boolean continuesContext(Pending pending, long syncVersion, LocalDate before) {
        if (syncVersion != pending.sync.version() || before == null || pending.contextBefore == null) {
            return false;
        }
        return !before.isBefore(pending.contextBefore) && !before.isAfter(pending.adjustmentBaseDate);
    }

    // 요청 위치는 응답 상관 키로만 쓰고, 조회는 서버가 보관한 계산용 커서에서 이어간다.
    private void selectionContextPage(Pending pending, LocalDate before) {
        Sync sync = pending.sync;
        try {
            if (!selections.current(sync)) {
                return;
            }
            LocalDate cursor;
            AdjustedPosition position;
            synchronized (pending) {
                cursor = pending.contextBefore;
                position = pending.contextPosition;
            }
            Interval interval = sync.request().interval();
            LocalDate from = calendar.start(cursor.minusMonths(contextPageMonths(interval)), interval);
            ContextPage page = stored() ? storedContextPage(pending, from, cursor) : providerContextPage(pending, from, cursor, position);

            synchronized (pending) {
                if (!selections.current(sync)) {
                    return;
                }
                if (page.bars().size() > 192 || !publisher.snapshot(sync, page.bars(), 0, page.checkedAt(), before,
                        page.next(), publishGuard(pending, page.bars()))) {
                    historyFailed(pending, before);
                    return;
                }
                pending.contextBefore = page.next();
                pending.contextPosition = page.position();
            }
        } catch (StockChartGateway.StaleAdjustedPosition failure) {
            synchronized (pending) {
                pending.contextPosition = AdjustedPosition.start();
                historyFailed(pending, before);
            }
        } catch (java.util.concurrent.CancellationException ignored) {
            // 이미 다른 선택으로 이동했다.
        } catch (RuntimeException failure) {
            historyFailed(pending, before);
        } finally {
            synchronized (pending) {
                pending.dateRequest = null;
                pending.dateRequestTrace = null;
            }
        }
    }

    private ContextPage providerContextPage(Pending pending, LocalDate from, LocalDate cursor, AdjustedPosition position) {
        Sync sync = pending.sync;
        StockDetailSelectionRequest request = sync.request();
        StockChartGateway.AdjustedPage window = gateway.adjustedPage(sync.memberId(), request.stockCode(),
                request.interval(), pending.adjustmentBaseDate, from, cursor.minusDays(1), position, selectionGuard(sync));
        List<Bar> page = bars(window.rows(), request.interval(), from);
        LocalDate next = window.next().isPresent() ? from : null;
        return new ContextPage(page, clock.instant(), next, window.next().orElse(null));
    }

    private ContextPage storedContextPage(Pending pending, LocalDate from, LocalDate cursor) {
        StockDetailSelectionRequest request = pending.sync.request();
        Interval interval = request.interval();
        LocalDate through = cursor.minusDays(1);
        StockChartHistoryRepository.Window cached = history.dateWindow(request.stockCode(), interval,
                pending.adjustmentBaseDate, from, through);
        DatedResult result = fillDates(pending, cached, history.missingDates(cached, interval, from, through), interval, from);
        return new ContextPage(result.bars(), result.checkedAt(), result.exhausted() ? null : from, null);
    }

    private record ContextPage(List<Bar> bars, Instant checkedAt, LocalDate next, AdjustedPosition position) {}

    private void historyFailed(Pending pending, LocalDate before) {
        synchronized (pending) {
            pending.dateRequest = null;
            pending.dateRequestTrace = null;
            selections.send(pending.sync, "stock-detail-history-error", Map.of("before", before.toString()));
        }
    }

    private boolean publish(Pending pending, List<Bar> bars, Instant checkedAt, LocalDate firstPage) {
        if (!pending.failed && bars.equals(pending.last)) {
            return true;
        }
        long revision = pending.revision + 1;
        if (!pending.failed && lastOnly(pending.last, bars)) {
            publisher.upsert(pending.sync, pending.revision, revision, bars.get(bars.size() - 1), checkedAt, publishGuard(pending, bars));
        } else if (!pending.failed && pending.sync.request().interval().intraday()
                && patchIfSmall(pending, bars, revision, checkedAt)) {
            // 장중에는 최대 192봉의 이동 창에서 달라진 봉만 보낸다.
        } else if (stored() && pending.sync.request().interval().intraday()) {
            var interval = pending.sync.request().interval();
            if (pending.revision == 0 && !bars.isEmpty() && pending.timeBefore == null
                    && bars.get(0).time().isAfter(history.intradayCutoff(interval))) {
                pending.timeBefore = bars.get(0).time();
            }
            var metadata = pending.timeBefore == null ? Map.<String, Object>of()
                    : Map.<String, Object>of("nextBeforeTime", pending.timeBefore.toString());
            if (!publisher.publishSnapshot(pending.sync, "stock-detail-chart", bars, revision, checkedAt,
                    metadata, Map.of(), latestSnapshotGuard(pending, bars, revision))) {
                return false;
            }
        } else {
            var next = pending.revision == 0 ? firstPage : pending.historyBefore;
            if (!publisher.snapshot(pending.sync, bars, revision, checkedAt, null, next, publishGuard(pending, bars))) {
                return false;
            }
            pending.historyBefore = next;
        }
        pending.revision = revision;
        pending.last = bars;
        pending.failed = false;
        return true;
    }

    private boolean patchIfSmall(Pending pending, List<Bar> bars, long revision, Instant checkedAt) {
        if (pending.last == null || pending.last.isEmpty() || bars.isEmpty()) {
            return false;
        }
        String first = bars.get(0).key();
        var next = new java.util.HashMap<String, Bar>();
        for (var bar : bars) {
            next.put(bar.key(), bar);
        }
        for (var old : pending.last) {
            if (old.key().compareTo(first) >= 0 && !next.containsKey(old.key())) {
                return false;
            }
            next.remove(old.key(), old);
        }
        if (next.size() > 8) {
            return false;
        }
        var changed = bars.stream().filter(bar -> next.containsKey(bar.key())).toList();
        publisher.patch(pending.sync, pending.revision, revision, changed, first, checkedAt, publishGuard(pending, bars));
        return true;
    }

    private boolean lastOnly(List<Bar> old, List<Bar> next) {
        if (old == null || old.isEmpty() || next.isEmpty()) {
            return false;
        }
        int size = next.size();
        return size == old.size() + 1 && next.subList(0, old.size()).equals(old)
                || size == old.size() && next.get(size - 1).key().equals(old.get(size - 1).key())
                && next.subList(0, size - 1).equals(old.subList(0, size - 1));
    }

    private void failed(Pending pending) {
        synchronized (pending) {
            boolean alreadyFailed = pending.failed;
            pending.failed = true;
            pending.schedule.finish(clock.instant(), false);
            if (!alreadyFailed) {
                selections.send(pending.sync, "stock-detail-state", Map.of("area", "CHART", "state", "TEMPORARY_FAILURE"));
            }
        }
    }

    private static final class Pending {
        final Sync sync;
        final LocalDate adjustmentBaseDate;
        volatile LocalDate intradayBasis;
        final ChartRefreshSchedule schedule = new ChartRefreshSchedule();
        List<Bar> last;
        long revision;
        boolean failed;
        LocalDate dateRequest;
        String dateRequestTrace;
        boolean dateLoaded;
        volatile boolean dateCompletionAdmitted;
        LocalDate historyBefore;
        LocalDate previousHistoryBefore;
        LocalDate contextBefore;
        AdjustedPosition contextPosition;
        final Map<LocalDate, PublishedDatePage> publishedDates = new java.util.LinkedHashMap<>();
        AdjustedPosition historyPosition;
        AdjustedPosition previousHistoryPosition;
        List<Bar> rest;
        Instant restTime;
        Instant retentionFrom;
        volatile Instant refreshWindowAt = Instant.EPOCH;
        Instant nextCorrectionCheck = Instant.EPOCH;
        volatile long sourceGeneration;
        volatile StockChartCoverage.Range correction;
        volatile boolean correctionFailed;
        Instant timeBefore;
        final Map<Instant, PublishedIntradayPage> publishedIntradayPages = new java.util.LinkedHashMap<>();
        TickFill latestTickFill;
        final Map<Instant, HistoryCursor> tickPositions = new ConcurrentHashMap<>();
        String timeRequest;
        String timeRequestTrace;
        final StockChartGaps gaps = new StockChartGaps();
        Instant nextTick = Instant.EPOCH;
        Long cumulativeVolume;
        LocalDate tradeDate;
        final TreeMap<Instant, Bar> ticks = new TreeMap<>();
        Pending(Sync sync, LocalDate adjustmentBaseDate) {
            this.sync = sync;
            this.adjustmentBaseDate = adjustmentBaseDate;
        }
    }
}
