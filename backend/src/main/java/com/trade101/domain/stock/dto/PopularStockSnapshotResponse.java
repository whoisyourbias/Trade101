package com.trade101.domain.stock.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

public record PopularStockSnapshotResponse(List<Row> items, Instant rankedAt, RankingStatus rankingStatus) {
    public PopularStockSnapshotResponse {
        items = List.copyOf(items);
        if (items.size() > 20 || items.stream().map(Row::stockCode).distinct().count() != items.size()) {
            throw new IllegalArgumentException("Invalid popular stock list");
        }
    }

    public enum RankingStatus { FRESH, STALE }

    public enum QuoteStatus { PENDING, AVAILABLE, PARTIAL, MISSING, STALE, UNAVAILABLE }

    public record Row(String stockCode, String stockName, int rank, BigDecimal referencePrice,
                      BigDecimal baseChangeRatePercent, BigDecimal previousBaseChangeRatePercent,
                      LocalDateTime referenceAt, BigDecimal currentPrice, BigDecimal changeAmount,
                      BigDecimal changeRatePercent, Instant quoteCheckedAt, QuoteStatus quoteStatus) {}
}
