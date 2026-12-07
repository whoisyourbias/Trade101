package com.trade101.domain.stock.service;

import com.trade101.domain.stock.dto.PopularStockSnapshotResponse;
import com.trade101.domain.stock.dto.PopularStockSnapshotResponse.RankingStatus;
import com.trade101.domain.stock.dto.PopularStockSnapshotResponse.Row;
import com.trade101.domain.stock.gateway.PopularStockGateway;
import com.trade101.domain.stock.gateway.PopularStockGateway.Ranking;
import com.trade101.domain.stock.gateway.PopularStockGateway.RankingReadTimeout;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;

@Service
public final class PopularStockSnapshotService {
    private static final Logger LOG = LoggerFactory.getLogger(PopularStockSnapshotService.class);
    private static final int MAX_ITEMS = 20;
    private static final Duration REFRESH_DELAY = Duration.ofSeconds(20);
    private static final Duration COLLECTION_BUDGET = Duration.ofSeconds(15);
    // 키움 요청의 호출 제한 대기 1초와 응답 읽기 제한 5초를 확보한다.
    private static final Duration RETRY_MINIMUM_BUDGET = Duration.ofSeconds(6);
    private static final Duration RANKING_TTL = Duration.ofSeconds(60);

    private final PopularStockGateway gateway;
    private final MeterRegistry meters;
    private final Clock clock;
    private final LongSupplier nanoTime;
    private final TaskScheduler scheduler;

    private ScheduledFuture<?> refreshTask;
    private volatile Snapshot snapshot;

    @Autowired
    public PopularStockSnapshotService(PopularStockGateway gateway, MeterRegistry meters,
                                       @Qualifier("popularStockTaskScheduler") TaskScheduler scheduler) {
        this(gateway, meters, scheduler, Clock.systemUTC(), System::nanoTime);
    }

    PopularStockSnapshotService(PopularStockGateway gateway, MeterRegistry meters, TaskScheduler scheduler,
                                Clock clock, LongSupplier nanoTime) {
        this.gateway = gateway;
        this.meters = meters;
        this.scheduler = scheduler;
        this.clock = clock;
        this.nanoTime = nanoTime;
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void start() {
        if (refreshTask == null) {
            refreshTask = scheduler.scheduleWithFixedDelay(this::refresh, REFRESH_DELAY);
        }
    }

    @PreDestroy
    public synchronized void stop() {
        if (refreshTask != null) {
            refreshTask.cancel(true);
        }
    }

    public PopularStockSnapshotResponse getSnapshot() {
        Snapshot current = snapshot;
        if (current == null) {
            throw new BusinessException(ErrorCode.POPULAR_RANKING_NOT_READY);
        }
        if (current.rankedAt() == null || !clock.instant().isBefore(current.rankedAt().plus(RANKING_TTL))) {
            throw new BusinessException(ErrorCode.POPULAR_RANKING_UNAVAILABLE);
        }
        return new PopularStockSnapshotResponse(current.items(), current.rankedAt(), current.status());
    }

    void refresh() {
        long started = nanoTime.getAsLong();
        long deadline = started + COLLECTION_BUDGET.toNanos();
        try {
            var ranking = collectRanking(deadline);
            var rows = ranking.stream()
                    .map(item -> new Row(item.stockCode(), item.stockName(), item.rank(), item.referencePrice(),
                            item.baseChangeRatePercent(), item.previousBaseChangeRatePercent(), item.referenceAt()))
                    .toList();
            snapshot = new Snapshot(clock.instant(), rows, RankingStatus.FRESH);
        } catch (RankingReadTimeout failure) {
            recordFailure("ranking_response_read", "timeout", started);
        } catch (BusinessException failure) {
            recordFailure("ranking", failure.getErrorCode().name(), started);
        } catch (RuntimeException failure) {
            recordFailure("unexpected", failure.getClass().getSimpleName(), started);
        }
    }

    private List<Ranking> collectRanking(long deadline) {
        var items = new ArrayList<Ranking>();
        var codes = new HashSet<String>();
        var cursors = new HashSet<String>();
        Optional<String> next = Optional.empty();
        boolean retried = false;
        do {
            checkDeadline(deadline);
            PopularStockGateway.RankingPage page;
            try {
                page = gateway.getRanking(next);
            } catch (RankingReadTimeout failure) {
                if (retried || Thread.currentThread().isInterrupted()
                        || deadline - nanoTime.getAsLong() < RETRY_MINIMUM_BUDGET.toNanos()) {
                    throw failure;
                }
                retried = true;
                LOG.debug("Retrying popular stock collection after response read timeout");
                page = gateway.getRanking(next);
            }
            checkDeadline(deadline);
            items.addAll(page.items());
            page.items().forEach(row -> codes.add(row.stockCode()));
            next = page.nextKey();
            if (next.isPresent() && !cursors.add(next.get())) {
                throw new BusinessException(ErrorCode.POPULAR_RANKING_UNAVAILABLE);
            }
        } while (codes.size() < MAX_ITEMS && next.isPresent());

        items.sort(Comparator.comparingInt(Ranking::rank));
        var distinct = new LinkedHashMap<String, Ranking>();
        items.forEach(row -> distinct.putIfAbsent(row.stockCode(), row));
        return distinct.values().stream().limit(MAX_ITEMS).toList();
    }

    private void checkDeadline(long deadline) {
        if (Thread.currentThread().isInterrupted() || nanoTime.getAsLong() - deadline >= 0) {
            throw new BusinessException(ErrorCode.POPULAR_RANKING_UNAVAILABLE);
        }
    }

    private void recordFailure(String stage, String reason, long started) {
        var previous = snapshot;
        snapshot = previous == null
                ? new Snapshot(null, List.of(), RankingStatus.STALE)
                : new Snapshot(previous.rankedAt(), previous.items(), RankingStatus.STALE);
        meters.counter("trade101.popular.stock.collection.failures", "stage", stage).increment();
        LOG.warn("Popular stock collection failed stage={} reason={} elapsedMs={}",
                stage, reason, TimeUnit.NANOSECONDS.toMillis(nanoTime.getAsLong() - started));
    }

    private record Snapshot(Instant rankedAt, List<Row> items, RankingStatus status) {}
}
