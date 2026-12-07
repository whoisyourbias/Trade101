package com.trade101.domain.stock.service;

import com.trade101.domain.stock.dto.PopularStockSnapshotResponse;
import com.trade101.domain.stock.dto.PopularStockSnapshotResponse.Row;
import com.trade101.domain.stock.gateway.PopularStockGateway;
import com.trade101.domain.stock.gateway.PopularStockGateway.Ranking;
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
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

@Service
public final class PopularStockSnapshotService {
    private static final Logger LOG = LoggerFactory.getLogger(PopularStockSnapshotService.class);
    private static final int MAX_ITEMS = 20;
    private static final Duration COLLECTION_BUDGET = Duration.ofSeconds(15);
    private static final Duration RANKING_TTL = Duration.ofSeconds(60);

    private final PopularStockGateway gateway;
    private final MeterRegistry meters;
    private final Clock clock;
    private final LongSupplier nanoTime;
    private final java.util.concurrent.ScheduledExecutorService worker =
            Executors.newSingleThreadScheduledExecutor(task -> new Thread(task, "popular-stock-snapshot"));

    private volatile Snapshot snapshot;

    @Autowired
    public PopularStockSnapshotService(PopularStockGateway gateway, MeterRegistry meters) {
        this(gateway, meters, Clock.systemUTC(), System::nanoTime);
    }

    PopularStockSnapshotService(PopularStockGateway gateway, MeterRegistry meters, Clock clock, LongSupplier nanoTime) {
        this.gateway = gateway;
        this.meters = meters;
        this.clock = clock;
        this.nanoTime = nanoTime;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        worker.scheduleWithFixedDelay(this::refresh, 0, 20, TimeUnit.SECONDS);
    }

    @PreDestroy
    public void stop() {
        worker.shutdownNow();
    }

    public PopularStockSnapshotResponse getSnapshot() {
        Snapshot current = snapshot;
        if (current == null) {
            throw new BusinessException(ErrorCode.POPULAR_RANKING_NOT_READY);
        }
        if (current.response() == null || !clock.instant().isBefore(current.rankedAt().plus(RANKING_TTL))) {
            throw new BusinessException(ErrorCode.POPULAR_RANKING_UNAVAILABLE);
        }
        return current.response();
    }

    synchronized void refresh() {
        long deadline = nanoTime.getAsLong() + COLLECTION_BUDGET.toNanos();
        try {
            var ranking = collectRanking(deadline);
            var rows = ranking.stream()
                    .map(item -> new Row(item.stockCode(), item.stockName(), item.rank(), item.referencePrice(),
                            item.baseChangeRatePercent(), item.previousBaseChangeRatePercent(), item.referenceAt()))
                    .toList();
            snapshot = new Snapshot(clock.instant(), new PopularStockSnapshotResponse(rows));
        } catch (BusinessException failure) {
            snapshot = new Snapshot(clock.instant(), null);
            countFailure("ranking");
        } catch (RuntimeException failure) {
            snapshot = new Snapshot(clock.instant(), null);
            countFailure("unexpected");
            LOG.warn("Popular stock collection failed ({})", failure.getClass().getSimpleName());
        }
    }

    private List<Ranking> collectRanking(long deadline) {
        var items = new ArrayList<Ranking>();
        var codes = new HashSet<String>();
        var cursors = new HashSet<String>();
        Optional<String> next = Optional.empty();
        do {
            checkDeadline(deadline);
            var page = gateway.getRanking(next);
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

    private void countFailure(String stage) {
        meters.counter("trade101.popular.stock.collection.failures", "stage", stage).increment();
    }

    private record Snapshot(Instant rankedAt, PopularStockSnapshotResponse response) {}
}
