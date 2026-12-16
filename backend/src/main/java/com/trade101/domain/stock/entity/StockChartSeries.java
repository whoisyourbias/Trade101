package com.trade101.domain.stock.entity;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import java.time.LocalDate;

public record StockChartSeries(String sourceEnvironment, String market, String code, Interval interval,
                               String adjustmentMode, int basisDateKey) {
    public StockChartSeries sharedIntraday() {
        if (interval != Interval.MINUTE && interval != Interval.HOUR) {
            throw new IllegalArgumentException("Expected a minute or hourly series");
        }
        return new StockChartSeries(sourceEnvironment, market, code, interval, adjustmentMode, 0);
    }

    public static StockChartSeries domestic(String source, String code, Interval interval, LocalDate basis) {
        boolean usesBasis = !interval.tickBased();
        int date = !usesBasis || basis == null ? 0 : basis.getYear() * 10000 + basis.getMonthValue() * 100 + basis.getDayOfMonth();
        return new StockChartSeries(source, "KRX", code, interval, "1", date);
    }
}
