package com.trade101.domain.stock.gateway;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.function.BooleanSupplier;

public interface StockChartGateway {
    List<Row> load(long memberId, String stockCode, Interval interval, LocalDate from, LocalDate asOf,
            BooleanSupplier current);

    default Window history(long memberId, String stockCode, Interval interval, LocalDate from, LocalDate asOf,
            BooleanSupplier current) {
        var rows = load(memberId, stockCode, interval, from, asOf, current);
        return new Window(rows, !rows.isEmpty());
    }

    record Window(List<Row> rows, boolean hasEarlier) {}

    record Row(LocalDate date, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close, long volume,
               LocalDateTime time) {
        public Row(LocalDate date, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close, long volume) {
            this(date, open, high, low, close, volume, null);
        }
    }
}
