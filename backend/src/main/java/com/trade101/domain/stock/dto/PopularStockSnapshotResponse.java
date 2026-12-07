package com.trade101.domain.stock.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record PopularStockSnapshotResponse(List<Row> items) {
    public record Row(String stockCode, String stockName, int rank, BigDecimal referencePrice,
                      BigDecimal baseChangeRatePercent, BigDecimal previousBaseChangeRatePercent,
                      LocalDateTime referenceAt) {}
}
