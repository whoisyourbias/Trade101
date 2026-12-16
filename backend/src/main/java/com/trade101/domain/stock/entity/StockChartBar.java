package com.trade101.domain.stock.entity;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;

public record StockChartBar(Instant start, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close,
                            long volume, Instant checkedAt, Source source) {
    public enum Source { REST, LIVE }

    public StockChartBar(Instant start, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close,
            long volume, Instant checkedAt) {
        this(start, open, high, low, close, volume, checkedAt, Source.REST);
    }

    public StockChartBar {
        open = price(open);
        high = price(high);
        low = price(low);
        close = price(close);
        if (volume < 0 || start.getNano() != 0 || high.compareTo(open.max(close).max(low)) < 0
                || low.compareTo(open.min(close)) > 0) {
            throw new IllegalArgumentException("Invalid confirmed stock bar");
        }
    }

    private static BigDecimal price(BigDecimal value) {
        var scaled = value.setScale(6, RoundingMode.UNNECESSARY);
        if (scaled.precision() > 20 || scaled.signum() < 0) {
            throw new IllegalArgumentException("Invalid stock chart price");
        }
        return scaled;
    }
}
