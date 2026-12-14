package com.trade101.domain.stock.gateway;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.function.BooleanSupplier;

public interface StockChartGateway {
    List<Row> load(long memberId, String stockCode, Interval interval, LocalDate from, LocalDate asOf,
            BooleanSupplier current);

    record Row(LocalDate date, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close, long volume) {}
}
