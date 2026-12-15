package com.trade101.domain.stock.gateway;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

public interface StockChartGateway {
    List<Row> load(long memberId, String stockCode, Interval interval, LocalDate from, LocalDate asOf,
            BooleanSupplier current);

    AdjustedPage adjustedPage(long memberId, String stockCode, Interval interval,
            LocalDate adjustmentBaseDate, LocalDate from, LocalDate through, AdjustedPosition position,
            BooleanSupplier current);

    final class StaleAdjustedPosition extends RuntimeException {}

    record AdjustedPage(List<Row> rows, Optional<AdjustedPosition> next) {}

    record AdjustedPosition(Optional<String> nextKey, List<Row> remaining, LocalDate scannedThrough) {
        public AdjustedPosition {
            remaining = List.copyOf(remaining);
        }

        public static AdjustedPosition start() {
            return new AdjustedPosition(Optional.empty(), List.of(), null);
        }
    }

    record Row(LocalDate date, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close, long volume,
               LocalDateTime time) {
        public Row(LocalDate date, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close, long volume) {
            this(date, open, high, low, close, volume, null);
        }
    }
}
