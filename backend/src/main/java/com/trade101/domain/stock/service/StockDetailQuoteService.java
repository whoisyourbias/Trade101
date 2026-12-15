package com.trade101.domain.stock.service;

import com.trade101.domain.stock.gateway.MarketDataGateway;
import com.trade101.domain.stock.gateway.StockTradeReceived;
import com.trade101.domain.stock.service.StockDetailSelectionService.Sync;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.sse.SseEventPublisher.MemberEvent;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class StockDetailQuoteService {
    private static final Logger log = LoggerFactory.getLogger(StockDetailQuoteService.class);
    private final Map<Long, Pending> quotes = new ConcurrentHashMap<>();
    private final StockDetailSelectionService selections;
    private final MarketDataGateway market;
    private final Executor executor;
    private final Clock clock;
    private final StockDetailMetrics metrics;

    public StockDetailQuoteService(StockDetailSelectionService selections, MarketDataGateway market,
            @Qualifier("stockDetailExecutor") Executor executor, Clock clock, StockDetailMetrics metrics) {
        this.selections = selections;
        this.market = market;
        this.executor = executor;
        this.clock = clock;
        this.metrics = metrics;
    }

    @EventListener
    void begin(Sync sync) {
        var pending = new Pending(sync);
        quotes.put(sync.memberId(), pending);
        try {
            executor.execute(() -> load(pending));
        } catch (RejectedExecutionException failure) {
            error(sync, "TEMPORARY_FAILURE");
        }
    }

    private void load(Pending pending) {
        Sync sync = pending.sync;
        if (!selections.current(sync)) {
            return;
        }
        try {
            metrics.count("quote_lookup");
            var quote = market.getStockDetailQuote(sync.memberId(), sync.request().stockCode());
            synchronized (pending) {
                pending.name = quote.stockName();
                if (quote.stockName() == null || quote.stockName().isBlank()) {
                    error(sync, "NOT_FOUND");
                    quotes.remove(sync.memberId(), pending);
                    return;
                }
                var value = pending.latest == null
                        ? new Value(quote.currentPrice(), quote.changeAmount(), quote.changeRatePercent(), clock.instant())
                        : pending.latest;
                publish(pending, value, "SNAPSHOT");
            }
        } catch (BusinessException failure) {
            String state = switch (failure.getErrorCode()) {
                case KIWOOM_CONNECTION_REQUIRED -> "ACCESS_LOST";
                case NOT_FOUND -> "NOT_FOUND";
                default -> "TEMPORARY_FAILURE";
            };
            if ("TEMPORARY_FAILURE".equals(state)) {
                log.warn("stock_detail_quote_failed code={}", failure.getErrorCode());
            }
            error(sync, state);
        } catch (RuntimeException failure) {
            log.warn("stock_detail_quote_failed type={}", failure.getClass().getSimpleName());
            error(sync, "TEMPORARY_FAILURE");
        }
    }

    @EventListener
    void trade(MemberEvent incoming) {
        if (!(incoming.event().data() instanceof StockTradeReceived trade)
                || trade.exchange() != StockTradeReceived.Exchange.KRX || trade.currentPrice() == null) {
            return;
        }
        var pending = quotes.get(incoming.event().audience().memberId());
        if (pending == null || !pending.sync.request().streamEpoch().equals(incoming.streamId())
                || !pending.sync.request().stockCode().equals(trade.subscriptionCode())) {
            return;
        }
        synchronized (pending) {
            Instant observedAt = incoming.event().receivedAt();
            if (pending.latest == null || !observedAt.isBefore(pending.latest.observedAt)) {
                pending.latest = new Value(trade.currentPrice(), trade.changeAmount(), trade.changeRatePercent(), observedAt);
            }
        }
    }

    @Scheduled(fixedDelay = 100)
    void emit() {
        var now = clock.instant();
        for (var pending : quotes.values()) {
            if (!selections.selected(pending.sync)) {
                quotes.remove(pending.sync.memberId(), pending);
                continue;
            }
            synchronized (pending) {
                if (pending.latest != null && pending.sent != null && !now.isBefore(pending.next)
                        && !pending.latest.sameValues(pending.sent)) {
                    publish(pending, pending.latest, "UPDATE");
                }
            }
        }
    }

    private void publish(Pending pending, Value value, String kind) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("kind", kind);
        payload.put("stockName", pending.name);
        payload.put("currentPrice", value.price);
        payload.put("changeAmount", value.change);
        payload.put("changeRatePercent", value.rate);
        payload.put("observedAt", value.observedAt.toString());
        selections.send(pending.sync, "stock-detail-quote", payload);
        pending.sent = value;
        pending.next = clock.instant().plusMillis(500);
    }

    private void error(Sync sync, String state) {
        selections.send(sync, "stock-detail-state", Map.of("area", "QUOTE", "state", state));
    }

    private record Value(BigDecimal price, BigDecimal change, BigDecimal rate, Instant observedAt) {
        boolean sameValues(Value other) {
            return equivalent(price, other.price) && equivalent(change, other.change) && equivalent(rate, other.rate);
        }
        private static boolean equivalent(BigDecimal first, BigDecimal second) {
            return first != null && second != null ? first.compareTo(second) == 0 : Objects.equals(first, second);
        }
    }

    private static final class Pending {
        final Sync sync;
        Value latest;
        Value sent;
        String name;
        Instant next;
        Pending(Sync sync) { this.sync = sync; }
    }
}
