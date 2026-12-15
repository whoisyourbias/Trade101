package com.trade101.domain.stock.dto;

import java.time.LocalDate;
import java.util.UUID;

public record StockDetailSelectionRequest(UUID streamEpoch, long selectionVersion, String stockCode,
        Interval interval, int rangeMonths, LocalDate startDate, LocalDate endDate) {
    private static final int MAX_MONTHS = 120;

    public StockDetailSelectionRequest(UUID streamEpoch, long selectionVersion, String stockCode,
            Interval interval, int rangeMonths) {
        this(streamEpoch, selectionVersion, stockCode, interval, rangeMonths, null, null);
    }
    public enum Interval {
        LIVE, SECOND, MINUTE, HOUR, DAY, WEEK, MONTH;

        public boolean intraday() {
            return this == LIVE || this == SECOND || this == MINUTE || this == HOUR;
        }

        public boolean tickBased() {
            return this == LIVE || this == SECOND;
        }
    }

    public boolean valid(LocalDate today) {
        if (streamEpoch == null || selectionVersion <= 0 || stockCode == null || !stockCode.matches("[0-9A-Z]{6}")
                || interval == null || rangeMonths < 1 || rangeMonths > MAX_MONTHS) {
            return false;
        }
        if (startDate == null && endDate == null) {
            return true;
        }
        return !interval.intraday() && startDate != null && endDate != null && startDate.getYear() >= 1
                && !startDate.isAfter(endDate) && !endDate.isAfter(today)
                && !startDate.isBefore(endDate.minusMonths(MAX_MONTHS));
    }
}
