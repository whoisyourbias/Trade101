package com.trade101.domain.stock.service;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.stock.gateway.StockChartGateway;
import com.trade101.domain.stock.gateway.StockChartGateway.AdjustedPosition;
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
    private final Map<Long, Pending> charts = new ConcurrentHashMap<>();
    private final StockDetailSelectionService selections;
    private final StockChartGateway gateway;
    private final KrxTradingCalendar calendar;
    private final StockDetailChartPublisher publisher;
    private final Executor executor;
    private final Clock clock;
    private final StockDetailMetrics metrics;

    StockDetailChartService(StockDetailSelectionService selections, StockChartGateway gateway, KrxTradingCalendar calendar,
            StockDetailChartPublisher publisher, @Qualifier("stockDetailExecutor") Executor executor, Clock clock, StockDetailMetrics metrics) {
        this.selections = selections;
        this.gateway = gateway;
        this.calendar = calendar;
        this.publisher = publisher;
        this.executor = executor;
        this.clock = clock;
        this.metrics = metrics;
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
        var merged = new java.util.ArrayList<>(pending.rest);
        for (var bar : pending.ticks.values()) {
            if (!now.isBefore(bar.time().plusSeconds(1))) {
                bar = new Bar(bar.startDate(), bar.endDate(), bar.open(), bar.high(), bar.low(), bar.close(),
                        bar.volume(), "FINAL", bar.time());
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
                sendTicks(pending, now);
                schedule(pending, now);
            } else {
                charts.remove(pending.sync.memberId(), pending);
            }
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
            executor.execute(() -> load(pending));
        } catch (RejectedExecutionException failure) {
            log.warn("stock_detail_chart_executor_full");
            failed(pending);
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
        LocalDate from = request.interval().intraday() ? date.minusDays(7)
                : date.minusMonths(request.startDate() == null ? Math.min(request.rangeMonths(), 6) : 6);
        if (request.startDate() != null && request.startDate().isAfter(from)) {
            from = request.startDate();
        }
        try {
            metrics.count("chart_lookup");
            var interval = request.interval();
            LocalDate boundary = calendar.start(from, interval);
            var initial = !interval.intraday() && pending.revision == 0
                    ? gateway.adjustedPage(sync.memberId(), request.stockCode(), interval, date, boundary, date,
                            AdjustedPosition.start(), () -> selections.current(sync))
                    : null;
            var rows = initial == null
                    ? gateway.load(sync.memberId(), request.stockCode(), interval, from, date, () -> selections.current(sync))
                    : initial.rows();
            var mapped = bars(rows, interval, from);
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

    public void history(Identity identity, UUID epoch, long version, long syncVersion, LocalDate before) {
        if (identity == null) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
        var pending = charts.get(identity.memberId());
        selections.requireHistory(identity, pending == null ? null : pending.sync, epoch, version);
        synchronized (pending) {
            if (syncVersion != pending.sync.version() || before == null || !before.equals(pending.historyBefore)) {
                throw new BusinessException(ErrorCode.STOCK_DETAIL_SELECTION_CONFLICT);
            }
            if (pending.historyRunning) {
                return;
            }
            pending.historyRunning = true;
        }
        try {
            executor.execute(() -> historyPage(pending, before));
        } catch (RejectedExecutionException failure) {
            historyFailed(pending, before);
        }
    }

    private void historyPage(Pending pending, LocalDate before) {
        var sync = pending.sync;
        try {
            if (!selections.current(sync)) {
                return;
            }
            var interval = sync.request().interval();
            LocalDate from = calendar.start(before.minusMonths(6), interval);
            var request = sync.request();
            LocalDate selectedStart = request.startDate() == null ? pending.adjustmentBaseDate.minusMonths(request.rangeMonths()) : request.startDate();
            LocalDate requestedFrom = calendar.start(selectedStart, interval);
            if (requestedFrom.isBefore(before) && requestedFrom.isAfter(from)) {
                from = requestedFrom;
            }
            var window = gateway.adjustedPage(sync.memberId(), request.stockCode(), interval,
                    pending.adjustmentBaseDate, from, before.minusDays(1), pending.historyPosition,
                    () -> selections.current(sync));
            var page = bars(window.rows(), interval, from);
            LocalDate next = window.next().isPresent() && (request.startDate() == null || from.isAfter(requestedFrom))
                    ? from : null;
            synchronized (pending) {
                if (!selections.current(sync)) {
                    return;
                }
                if (page.size() > 192 || !publisher.snapshot(sync, page, 0, clock.instant(), before, next)) {
                    historyFailed(pending, before);
                    return;
                }
                pending.historyRunning = false;
                pending.historyBefore = next;
                pending.historyPosition = next == null ? null : window.next().orElseThrow();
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
        }
    }

    private void historyFailed(Pending pending, LocalDate before) {
        synchronized (pending) {
            pending.historyRunning = false;
            selections.send(pending.sync, "stock-detail-history-error", Map.of("before", before.toString()));
        }
    }

    private boolean publish(Pending pending, List<Bar> bars, Instant checkedAt, LocalDate firstPage) {
        if (!pending.failed && bars.equals(pending.last)) {
            return true;
        }
        long revision = pending.revision + 1;
        if (!pending.failed && lastOnly(pending.last, bars)) {
            publisher.upsert(pending.sync, pending.revision, revision, bars.get(bars.size() - 1), checkedAt);
        } else if (!pending.failed && pending.sync.request().interval().intraday()
                && patchIfSmall(pending, bars, revision, checkedAt)) {
            // 장중에는 최대 192봉의 이동 창에서 달라진 봉만 보낸다.
        } else {
            var next = pending.revision == 0 ? firstPage : pending.historyBefore;
            if (!publisher.snapshot(pending.sync, bars, revision, checkedAt, null, next)) {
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
        publisher.patch(pending.sync, pending.revision, revision, changed, first, checkedAt);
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
        final ChartRefreshSchedule schedule = new ChartRefreshSchedule();
        List<Bar> last;
        long revision;
        boolean failed;
        boolean historyRunning;
        LocalDate historyBefore;
        AdjustedPosition historyPosition;
        List<Bar> rest;
        Instant restTime;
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
