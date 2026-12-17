package com.trade101.domain.stock.service;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.domain.stock.entity.StockChartBar;
import com.trade101.domain.stock.entity.StockChartSeries;
import com.trade101.domain.stock.gateway.StockChartCollectionEvents;
import com.trade101.domain.stock.gateway.StockTradeReceived;
import com.trade101.domain.stock.repository.StockChartHistoryRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
class StockChartCollectionService {
    private static final Logger log = LoggerFactory.getLogger(StockChartCollectionService.class);
    private static final int MAX_SYMBOLS = 20;
    private final StockChartHistoryRepository repository;
    private final KrxTradingCalendar calendar;
    private final Clock clock;
    private final String source;
    private final boolean enabled;
    private final ArrayBlockingQueue<Object> events = new ArrayBlockingQueue<>(8192);
    private final AtomicBoolean lostEvents = new AtomicBoolean();
    private final Map<String, Session> sessions = new HashMap<>();
    private final Map<String, Instant> joined = new HashMap<>();
    private volatile StockChartCollectionEvents.Subscription latest;
    private boolean started;

    StockChartCollectionService(StockChartHistoryRepository repository, KrxTradingCalendar calendar, Clock clock,
            @Value("${trade101.kiwoom.base-url:https://mockapi.kiwoom.com}") String source,
            @Value("${trade101.stock-chart.public-collection-enabled:false}") boolean enabled) {
        this.repository = repository;
        this.calendar = calendar;
        this.clock = clock;
        this.source = source;
        this.enabled = enabled;
    }

    @EventListener
    void subscription(StockChartCollectionEvents.Subscription event) {
        if (enabled) {
            latest = event;
            offer(event);
        }
    }

    @EventListener
    void trade(StockChartCollectionEvents.Trade event) {
        if (enabled && event.trade().exchange() == StockTradeReceived.Exchange.KRX) {
            offer(event);
        }
    }

    private void offer(Object event) {
        if (!events.offer(event)) {
            lostEvents.set(true);
        }
    }

    boolean connected() {
        var subscription = latest;
        return subscription != null && !subscription.accepted().isEmpty();
    }

    @Scheduled(fixedDelay = 50, scheduler = "stockChartCollectionScheduler")
    void drain() {
        if (!enabled || !repository.available()) {
            return;
        }
        try {
            var now = clock.instant();
            if (!started) {
                recoverOpenSessions(now);
            }
            if (lostEvents.getAndSet(false)) {
                events.clear();
                for (var code : new ArrayList<>(sessions.keySet())) {
                    stop(code, now);
                }
            }
            for (int i = 0; i < 512; i++) {
                var event = events.poll();
                if (event == null) {
                    break;
                }
                if (event instanceof StockChartCollectionEvents.Subscription change) {
                    apply(change, change.at());
                } else if (event instanceof StockChartCollectionEvents.Trade trade) {
                    capture(trade);
                }
            }
            var current = latest;
            if (current != null && events.isEmpty() && !lostEvents.get()) {
                apply(current, now);
            }
        } catch (RuntimeException failure) {
            lostEvents.set(true);
            log.warn("stock_chart_public_collection_retry type={}", failure.getClass().getSimpleName());
        }
    }

    private void recoverOpenSessions(Instant now) {
        for (var old : repository.activeCollection(source)) {
            var through = sessionBoundary(old.day(), now);
            var from = old.confirmed() == null ? old.joined() : old.confirmed();
            repository.endCollection(old.key(), old.day(), old.epoch(), from, through);
        }
        started = true;
    }

    private void apply(StockChartCollectionEvents.Subscription event, Instant now) {
        LocalDate day = now.atZone(KrxTradingCalendar.KST).toLocalDate();
        Set<String> desired = event.desired().size() <= MAX_SYMBOLS ? event.desired() : Set.of();
        joined.keySet().retainAll(desired);
        desired.forEach(code -> joined.putIfAbsent(code, fromSeconds(event.at())));
        var close = calendar.periodClose(day, Interval.SECOND).orElse(Instant.MIN);
        boolean open = calendar.open(now) || (!now.isBefore(close) && now.isBefore(close.plusSeconds(60)));
        for (var code : new ArrayList<>(sessions.keySet())) {
            var existing = sessions.get(code);
            if (!open || !desired.contains(code) || !event.accepted().contains(code)
                    || !existing.epoch.equals(event.epoch()) || !existing.day.equals(day)) {
                stop(code, now);
            }
        }
        if (!open) {
            return;
        }
        for (var code : event.accepted()) {
            if (!desired.contains(code) || sessions.containsKey(code)) {
                continue;
            }
            var from = joined.getOrDefault(code, fromSeconds(now));
            var sessionOpen = calendar.sessionOpen(day);
            if (from.isBefore(sessionOpen)) {
                from = sessionOpen;
            }
            var boundary = sessionBoundary(day, now);
            if (!from.isBefore(close.plusSeconds(1))) {
                continue;
            }
            var key = key(code);
            repository.beginCollection(key, day, event.epoch(), from, boundary);
            repository.enqueueCollectionGap(key, day, from, boundary);
            sessions.put(code, new Session(day, event.epoch(), boundary));
            joined.put(code, boundary);
        }
    }

    private void stop(String code, Instant now) {
        var session = sessions.get(code);
        var through = sessionBoundary(session.day, now);
        repository.endCollection(key(code), session.day, session.epoch, session.confirmed, through);
        sessions.remove(code);
        if (joined.containsKey(code)) {
            joined.put(code, through);
        }
    }

    private void capture(StockChartCollectionEvents.Trade event) {
        var trade = event.trade();
        var session = sessions.get(trade.subscriptionCode());
        if (session == null || !session.epoch.equals(event.epoch())) {
            return;
        }
        var received = event.receivedAt();
        if (!session.day.equals(received.atZone(KrxTradingCalendar.KST).toLocalDate())) {
            return;
        }
        var at = trade.tradeTime() == null ? null : session.day.atTime(trade.tradeTime())
                .atZone(KrxTradingCalendar.KST).toInstant();
        if (at == null || at.isAfter(received) || at.isBefore(calendar.sessionOpen(session.day))
                || !at.isBefore(sessionBoundary(session.day, received))
                || trade.tradeQuantity() == null || trade.tradeQuantity() <= 0 || trade.cumulativeVolume() == null
                || trade.cumulativeVolume() < trade.tradeQuantity()
                || trade.currentPrice() == null || trade.currentPrice().signum() <= 0) {
            session.previous = null;
            session.current = null;
            return;
        }
        var next = new Tick(at, trade.currentPrice(), trade.tradeQuantity(), trade.cumulativeVolume());
        var prior = session.previous;
        if (next.equals(prior)) {
            return;
        }
        if (prior == null || next.at.isBefore(prior.at) || next.cumulative - prior.cumulative != next.quantity) {
            session.current = null;
            session.previous = next;
            return;
        }
        if (next.at.isAfter(prior.at)) {
            if (session.current != null) {
                var from = session.current.start();
                repository.enqueueCollectionGap(key(trade.subscriptionCode()), session.day, session.confirmed, from);
                if (repository.saveCollected(key(trade.subscriptionCode()), session.day, session.epoch, session.current,
                        next.at, prior.cumulative)) {
                    session.confirmed = next.at;
                }
            } else if (session.confirmed.isBefore(next.at)) {
                repository.enqueueCollectionGap(key(trade.subscriptionCode()), session.day, session.confirmed, next.at);
                session.confirmed = next.at;
            }
            session.current = makeBar(next, received);
        } else if (session.current != null) {
            var bar = session.current;
            session.current = new StockChartBar(bar.start(), bar.open(), bar.high().max(next.price),
                    bar.low().min(next.price), next.price, Math.addExact(bar.volume(), next.quantity),
                    received, StockChartBar.Source.LIVE);
        }
        session.previous = next;
    }

    private Instant sessionBoundary(LocalDate day, Instant now) {
        var ceiling = calendar.periodClose(day, Interval.SECOND).orElse(now).plusSeconds(1);
        var observed = fromSeconds(now).plusSeconds(1);
        return observed.isBefore(ceiling) ? observed : ceiling;
    }

    private StockChartSeries key(String code) {
        return StockChartSeries.domestic(source, code, Interval.SECOND, null);
    }

    private static Instant fromSeconds(Instant at) {
        return at.truncatedTo(ChronoUnit.SECONDS);
    }

    private static StockChartBar makeBar(Tick tick, Instant checkedAt) {
        return new StockChartBar(tick.at, tick.price, tick.price, tick.price, tick.price,
                tick.quantity, checkedAt, StockChartBar.Source.LIVE);
    }

    private record Tick(Instant at, BigDecimal price, long quantity, long cumulative) {}

    private static final class Session {
        final LocalDate day;
        final UUID epoch;
        Instant confirmed;
        Tick previous;
        StockChartBar current;

        Session(LocalDate day, UUID epoch, Instant confirmed) {
            this.day = day;
            this.epoch = epoch;
            this.confirmed = confirmed;
        }
    }
}
