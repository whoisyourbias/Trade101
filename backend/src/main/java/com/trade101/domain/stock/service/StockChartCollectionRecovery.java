package com.trade101.domain.stock.service;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.domain.stock.entity.StockChartBar;
import com.trade101.domain.stock.entity.StockChartCoverage;
import com.trade101.domain.stock.gateway.StockChartGateway;
import com.trade101.domain.stock.repository.StockChartHistoryRepository;
import com.trade101.domain.stock.repository.StockChartHistoryRepository.CollectionGap;
import com.trade101.global.observability.StockChartTrace;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
class StockChartCollectionRecovery {
    private static final Logger log = LoggerFactory.getLogger(StockChartCollectionRecovery.class);
    private final StockChartHistoryRepository repository;
    private final StockChartGateway gateway;
    private final KrxTradingCalendar calendar;
    private final StockChartCollectionService collection;
    private final StockChartRequestPriority priority;
    private final Clock clock;
    private final String source;
    private final boolean enabled;
    private final LinkedHashMap<Long, Position> positions = new LinkedHashMap<>();

    StockChartCollectionRecovery(StockChartHistoryRepository repository, StockChartGateway gateway,
            KrxTradingCalendar calendar, StockChartCollectionService collection, StockChartRequestPriority priority,
            Clock clock, @Value("${trade101.kiwoom.base-url:https://mockapi.kiwoom.com}") String source,
            @Value("${trade101.stock-chart.public-collection-enabled:false}") boolean enabled) {
        this.repository = repository;
        this.gateway = gateway;
        this.calendar = calendar;
        this.collection = collection;
        this.priority = priority;
        this.clock = clock;
        this.source = source;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelay = 250, scheduler = "stockChartMaintenanceScheduler")
    void refill() {
        if (!enabled || !repository.available()) {
            return;
        }
        var now = clock.instant();
        boolean open = calendar.open(now);
        if (open && !collection.connected()) {
            return;
        }
        var cutoff = calendar.intradayStart(Interval.SECOND, now);
        if (cutoff.isEmpty()) {
            return;
        }
        try (var permit = priority.backgroundPage(open)) {
            if (permit == null) {
                return;
            }
            var job = repository.claimCollectionGap(source, now, cutoff.orElseThrow());
            if (job != null) {
                run(job, cutoff.orElseThrow());
            }
        }
    }

    private void run(CollectionGap job, Instant cutoff) {
        try (var trace = StockChartTrace.open("chart-refill-" + job.token())) {
            var lower = job.from().isBefore(cutoff) ? cutoff : job.from();
            var position = positions.remove(job.id());
            if (position != null && (position.generation != job.generation() || position.from.isBefore(lower))) {
                position = null;
            }
            if (position == null) {
                var spans = repository.window(job.key(), lower, job.through(), 1).coverage();
                var missing = StockChartCoverage.missing(lower, job.through(), spans);
                if (missing.isEmpty()) {
                    repository.storeCollectionGap(job, List.of(), null, cutoff, clock, Duration.ZERO);
                    return;
                }
                var range = missing.get(missing.size() - 1);
                position = new Position(job.generation(), range.from(), range.through(), null);
            }
            long started = System.nanoTime();
            var page = gateway.collectionTickPage(job.key().code(), local(position.from), local(position.through),
                    Optional.ofNullable(position.cursor));
            StockChartTrace.phase("collection_refill_source", started);
            var now = clock.instant();
            var bars = page.rows().stream().map(row -> new StockChartBar(instant(row.time()), row.open(), row.high(),
                    row.low(), row.close(), row.volume(), now)).toList();
            StockChartCoverage verified = null;
            if (page.coveredFrom() != null && page.coveredThrough() != null
                    && page.coveredFrom().isBefore(page.coveredThrough())) {
                verified = new StockChartCoverage(instant(page.coveredFrom()), instant(page.coveredThrough()),
                        bars.isEmpty() ? StockChartCoverage.Kind.NO_TRADE : StockChartCoverage.Kind.COMPLETE, now);
            }
            boolean next = page.next().isPresent();
            var retry = !next && verified == null ? Duration.ofSeconds(30) : Duration.ZERO;
            boolean accepted = repository.storeCollectionGap(job, bars, verified, cutoff, clock, retry);
            StockChartTrace.result("public_refill", job.key().code(), job.key().interval().name(),
                    position.from, position.through, !accepted ? "stale" : next ? "continued" : "page_saved");
            if (accepted && next) {
                if (positions.size() >= 64) {
                    positions.remove(positions.keySet().iterator().next());
                }
                positions.put(job.id(), new Position(position.generation, position.from, position.through,
                        page.next().orElseThrow()));
            }
        } catch (RuntimeException failure) {
            repository.retryCollectionGap(job, clock.instant());
            log.warn("stock_chart_collection_gap_retry jobId={} type={}", job.id(), failure.getClass().getSimpleName());
        }
    }

    private static LocalDateTime local(Instant timestamp) {
        return LocalDateTime.ofInstant(timestamp, KrxTradingCalendar.KST);
    }

    private static Instant instant(LocalDateTime timestamp) {
        return timestamp.atZone(KrxTradingCalendar.KST).toInstant();
    }

    private record Position(long generation, Instant from, Instant through, StockChartGateway.TickPosition cursor) {}
}
