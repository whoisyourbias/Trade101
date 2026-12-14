package com.trade101.domain.stock.service;

import com.trade101.domain.stock.dto.PopularStockSnapshotResponse.QuoteStatus;
import com.trade101.domain.stock.dto.PopularStockSnapshotResponse.RankingStatus;
import com.trade101.domain.stock.dto.PopularStockSnapshotResponse.Row;
import com.trade101.domain.stock.dto.PopularStockSnapshotResponse;
import com.trade101.domain.stock.gateway.PopularStockGateway.Quote;
import com.trade101.domain.stock.gateway.PopularStockGateway.Ranking;
import com.trade101.domain.stock.gateway.PopularStockGateway.RankingReadTimeout;
import com.trade101.domain.stock.gateway.PopularStockGateway;
import com.trade101.domain.stock.gateway.PopularSymbols;
import com.trade101.domain.stock.gateway.LatestQuoteGateway;
import com.trade101.domain.stock.gateway.StockTradeReceived;
import com.trade101.global.event.EventAudience;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.time.CollectionDeadline;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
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
    private ApplicationEventPublisher events = event -> {};

    @Autowired
    void setEvents(ApplicationEventPublisher events) {
        this.events = events;
    }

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

    private LatestQuoteGateway latestQuotes = (audience, code) -> Optional.empty();

    @Autowired(required = false)
    void setLatestQuotes(LatestQuoteGateway latestQuotes) {
        this.latestQuotes = latestQuotes;
    }

    private Row mergeLatest(Row row) {
        return latestQuotes.find(EventAudience.service(), row.stockCode())
                .filter(event -> row.quoteCheckedAt() == null || !event.receivedAt().isBefore(row.quoteCheckedAt()))
                .map(event -> {
                    var trade = (StockTradeReceived) event.data();
                    boolean partial = trade.currentPrice() == null || trade.changeAmount() == null
                            || trade.changeRatePercent() == null;
                    return new Row(row.stockCode(), row.stockName(), row.rank(), row.referencePrice(),
                            row.baseChangeRatePercent(), row.previousBaseChangeRatePercent(), row.referenceAt(),
                            trade.currentPrice(), trade.changeAmount(), trade.changeRatePercent(), event.receivedAt(),
                            partial ? QuoteStatus.PARTIAL : QuoteStatus.AVAILABLE);
                }).orElse(row);
    }

    public PopularStockSnapshotResponse getSnapshot() {
        Snapshot current = snapshot;
        if (current == null) {
            throw new BusinessException(ErrorCode.POPULAR_RANKING_NOT_READY);
        }
        if (current.rankedAt() == null || !clock.instant().isBefore(current.rankedAt().plus(RANKING_TTL))) {
            throw new BusinessException(ErrorCode.POPULAR_RANKING_UNAVAILABLE);
        }
        return new PopularStockSnapshotResponse(current.items().stream().map(this::mergeLatest).toList(), current.rankedAt(), current.status());
    }

    void refresh() {
        long started = nanoTime.getAsLong();
        var deadline = CollectionDeadline.after(COLLECTION_BUDGET, nanoTime);
        String collectionId = UUID.randomUUID().toString();
        try (var context = MDC.putCloseable("collectionId", collectionId)) {
            LOG.debug("Popular stock collection started collectionId={} startedAt={}", collectionId, clock.instant());
            collectAndPublish(deadline, started);
            LOG.debug("Popular stock collection finished collectionId={} elapsedMs={}", collectionId,
                    TimeUnit.NANOSECONDS.toMillis(nanoTime.getAsLong() - started));
        }
    }

    private void collectAndPublish(CollectionDeadline deadline, long started) {
        RankingCollection collection;
        try {
            collection = collectRanking(deadline);
        } catch (RankingReadTimeout failure) {
            recordRankingFailure("ranking_response_read", "timeout", started);
            return;
        } catch (BusinessException failure) {
            recordRankingFailure("ranking", failure.getErrorCode().name(), started);
            return;
        } catch (RuntimeException failure) {
            recordRankingFailure("unexpected", failure.getClass().getSimpleName(), started);
            return;
        }

        var ranking = collection.ranking();
        Instant rankedAt = collection.rankedAt();
        if (collection.limit() != null) {
            var previous = snapshot;
            var retained = previous == null ? Map.<String, ObservedQuote>of() : previous.lastQuotes();
            snapshot = snapshotOf(ranking, rankedAt, retained, retained, RankingStatus.STALE, QuoteStatus.STALE);
            logFailure("ranking_continuation", collection.limit().getErrorCode().name(), started);
        } else if (ranking.isEmpty()) {
            events.publishEvent(new PopularSymbols(List.of()));
            snapshot = new Snapshot(rankedAt, List.of(), RankingStatus.FRESH, Map.of());
        } else {
            events.publishEvent(new PopularSymbols(ranking.stream().map(Ranking::stockCode).toList()));
            refreshQuotes(ranking, rankedAt, deadline, started);
        }
    }

    private void refreshQuotes(List<Ranking> ranking, Instant rankedAt, CollectionDeadline deadline, long started) {
        List<String> codes = ranking.stream().map(Ranking::stockCode).toList();
        var retained = new HashMap<String, ObservedQuote>();
        var previous = snapshot;
        if (previous != null) {
            codes.forEach(code -> {
                var observation = previous.lastQuotes().get(code);
                if (observation != null) {
                    retained.put(code, observation);
                }
            });
        }
        if (previous == null || previous.rankedAt() == null
                || !rankedAt.isBefore(previous.rankedAt().plus(RANKING_TTL))) {
            snapshot = snapshotOf(ranking, rankedAt, Map.of(), retained, RankingStatus.FRESH, QuoteStatus.PENDING);
        }

        try {
            checkDeadline(deadline);
            var quotes = gateway.getQuotes(codes, deadline);
            checkDeadline(deadline);
            Instant checkedAt = clock.instant();
            var current = new HashMap<String, ObservedQuote>();
            codes.forEach(code -> {
                var quote = quotes.get(code);
                if (quote != null) {
                    current.put(code, new ObservedQuote(quote, checkedAt));
                }
            });
            var updated = new HashMap<>(retained);
            updated.putAll(current);
            var candidate = snapshotOf(ranking, rankedAt, current, updated, RankingStatus.FRESH, QuoteStatus.AVAILABLE);
            checkDeadline(deadline);
            snapshot = candidate;
        } catch (BusinessException failure) {
            snapshot = snapshotOf(ranking, rankedAt, retained, retained, RankingStatus.FRESH, QuoteStatus.STALE);
            logFailure("quotes", failure.getErrorCode().name(), started);
        } catch (RuntimeException failure) {
            snapshot = snapshotOf(ranking, rankedAt, retained, retained, RankingStatus.FRESH, QuoteStatus.STALE);
            logFailure("quotes_unexpected", failure.getClass().getSimpleName(), started);
        }
    }

    private static Snapshot snapshotOf(List<Ranking> ranking, Instant rankedAt, Map<String, ObservedQuote> visible,
                                       Map<String, ObservedQuote> retained, RankingStatus rankingStatus,
                                       QuoteStatus quoteStatus) {
        var rows = ranking.stream().map(item -> row(item, visible.get(item.stockCode()), quoteStatus)).toList();
        return new Snapshot(rankedAt, rows, rankingStatus, Map.copyOf(retained));
    }

    private static Row row(Ranking item, ObservedQuote observation, QuoteStatus status) {
        if (observation == null) {
            QuoteStatus missing = switch (status) {
                case AVAILABLE -> QuoteStatus.MISSING;
                case STALE -> QuoteStatus.UNAVAILABLE;
                default -> status;
            };
            return new Row(item.stockCode(), item.stockName(), item.rank(), item.referencePrice(),
                    item.baseChangeRatePercent(), item.previousBaseChangeRatePercent(), item.referenceAt(),
                    null, null, null, null, missing);
        }
        Quote quote = observation.quote();
        boolean partial = quote.currentPrice() == null || quote.changeAmount() == null
                || quote.changeRatePercent() == null;
        return new Row(item.stockCode(), item.stockName(), item.rank(), item.referencePrice(),
                item.baseChangeRatePercent(), item.previousBaseChangeRatePercent(), item.referenceAt(),
                quote.currentPrice(), quote.changeAmount(), quote.changeRatePercent(), observation.checkedAt(),
                status == QuoteStatus.AVAILABLE && partial ? QuoteStatus.PARTIAL : status);
    }

    private RankingCollection collectRanking(CollectionDeadline deadline) {
        var items = new ArrayList<Ranking>();
        var codes = new HashSet<String>();
        var cursors = new HashSet<String>();
        Optional<String> next = Optional.empty();
        boolean retried = false;
        Instant rankedAt = null;
        BusinessException limit = null;
        do {
            PopularStockGateway.RankingPage page;
            try {
                checkDeadline(deadline);
                try {
                    page = gateway.getRanking(next, deadline);
                } catch (RankingReadTimeout failure) {
                    if (retried || Thread.currentThread().isInterrupted()
                            || deadline.remainingNanos() < RETRY_MINIMUM_BUDGET.toNanos()) {
                        throw failure;
                    }
                    retried = true;
                    LOG.debug("Retrying popular stock collection after response read timeout");
                    page = gateway.getRanking(next, deadline);
                }
                checkDeadline(deadline);
            } catch (BusinessException failure) {
                if (items.isEmpty() || Thread.currentThread().isInterrupted()
                        || (!deadline.expired() && failure.getErrorCode() != ErrorCode.KIWOOM_RATE_LIMIT)) {
                    throw failure;
                }
                limit = failure;
                break;
            }
            if (!page.items().isEmpty() || items.isEmpty()) {
                rankedAt = clock.instant();
            }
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
        return new RankingCollection(distinct.values().stream().limit(MAX_ITEMS).toList(), rankedAt, limit);
    }

    private void checkDeadline(CollectionDeadline deadline) {
        if (Thread.currentThread().isInterrupted() || deadline.expired()) {
            throw new BusinessException(ErrorCode.POPULAR_RANKING_UNAVAILABLE);
        }
    }

    private void recordRankingFailure(String stage, String reason, long started) {
        var previous = snapshot;
        snapshot = previous == null
                ? new Snapshot(null, List.of(), RankingStatus.STALE, Map.of())
                : new Snapshot(previous.rankedAt(), previous.items(), RankingStatus.STALE, previous.lastQuotes());
        logFailure(stage, reason, started);
    }

    private void logFailure(String stage, String reason, long started) {
        meters.counter("trade101.popular.stock.collection.failures", "stage", stage).increment();
        LOG.warn("Popular stock collection failed collectionId={} stage={} reason={} elapsedMs={}",
                MDC.get("collectionId"), stage, reason, TimeUnit.NANOSECONDS.toMillis(nanoTime.getAsLong() - started));
    }

    private record RankingCollection(List<Ranking> ranking, Instant rankedAt, BusinessException limit) {}

    private record ObservedQuote(Quote quote, Instant checkedAt) {}

    private record Snapshot(Instant rankedAt, List<Row> items, RankingStatus status,
                            Map<String, ObservedQuote> lastQuotes) {}
}
