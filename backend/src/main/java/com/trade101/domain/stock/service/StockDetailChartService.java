package com.trade101.domain.stock.service;

import com.trade101.domain.stock.gateway.StockChartGateway;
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
        var pending = new Pending(sync);
        charts.put(sync.memberId(), pending);
        schedule(pending, clock.instant());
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
                pending.schedule.trade();
            }
        }
    }

    @Scheduled(fixedDelay = 250)
    void check() {
        var now = clock.instant();
        for (var pending : charts.values()) {
            if (selections.selected(pending.sync)) {
                schedule(pending, now);
            } else {
                charts.remove(pending.sync.memberId(), pending);
            }
        }
    }

    private void schedule(Pending pending, Instant now) {
        var close = calendar.periodClose(now.atZone(KrxTradingCalendar.KST).toLocalDate(),
                pending.sync.request().interval()).orElse(null);
        synchronized (pending) {
            if (!pending.schedule.start(now, calendar.open(now), close)) {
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
        LocalDate date = LocalDate.now(clock.withZone(KrxTradingCalendar.KST));
        LocalDate from = date.minusMonths(request.rangeMonths());
        try {
            metrics.count("chart_lookup");
            var rows = gateway.load(sync.memberId(), request.stockCode(), request.interval(), from, date,
                    () -> selections.current(sync));
            Instant checkedAt = clock.instant();
            var mapped = new TreeMap<LocalDate, Bar>();
            for (var row : rows) {
                LocalDate start = calendar.start(row.date(), request.interval());
                LocalDate end = calendar.end(start, request.interval());
                if (!end.isBefore(from)) {
                    mapped.put(start, new Bar(start, end, row.open().stripTrailingZeros(), row.high().stripTrailingZeros(),
                            row.low().stripTrailingZeros(), row.close().stripTrailingZeros(), row.volume(),
                            calendar.status(row.date(), request.interval(), checkedAt)));
                }
            }
            if (mapped.size() > 192) {
                log.warn("stock_detail_chart_exceeds_maximum_bars size={}", mapped.size());
                failed(pending);
                return;
            }
            if (!selections.current(sync)) {
                return;
            }
            synchronized (pending) {
                if (!publish(pending, List.copyOf(mapped.values()), checkedAt)) {
                    log.warn("stock_detail_chart_snapshot_exceeds_frame_budget size={}", mapped.size());
                    failed(pending);
                    return;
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

    private boolean publish(Pending pending, List<Bar> bars, Instant checkedAt) {
        if (!pending.failed && bars.equals(pending.last)) {
            return true;
        }
        long revision = pending.revision + 1;
        if (!pending.failed && lastOnly(pending.last, bars)) {
            publisher.upsert(pending.sync, pending.revision, revision, bars.get(bars.size() - 1), checkedAt);
        } else if (!publisher.snapshot(pending.sync, bars, revision, checkedAt)) {
            return false;
        }
        pending.revision = revision;
        pending.last = bars;
        pending.failed = false;
        return true;
    }

    private boolean lastOnly(List<Bar> old, List<Bar> next) {
        if (old == null || old.isEmpty() || next.isEmpty()) {
            return false;
        }
        int size = next.size();
        return size == old.size() + 1 && next.subList(0, old.size()).equals(old)
                || size == old.size() && next.get(size - 1).startDate().equals(old.get(size - 1).startDate())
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
        final ChartRefreshSchedule schedule = new ChartRefreshSchedule();
        List<Bar> last;
        long revision;
        boolean failed;
        Pending(Sync sync) { this.sync = sync; }
    }
}
