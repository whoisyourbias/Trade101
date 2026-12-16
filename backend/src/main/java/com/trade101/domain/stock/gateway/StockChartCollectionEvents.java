package com.trade101.domain.stock.gateway;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public final class StockChartCollectionEvents {
    private StockChartCollectionEvents() {
    }

    public record Subscription(UUID epoch, Set<String> desired, Set<String> accepted, Instant at) {
        public Subscription {
            desired = Set.copyOf(desired);
            accepted = Set.copyOf(accepted);
        }
    }

    public record Trade(UUID epoch, StockTradeReceived trade, Instant receivedAt) {}
}
