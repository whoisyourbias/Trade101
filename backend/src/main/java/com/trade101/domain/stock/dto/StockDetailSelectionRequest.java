package com.trade101.domain.stock.dto;

import java.util.UUID;

public record StockDetailSelectionRequest(UUID streamEpoch, long selectionVersion, String stockCode,
        Interval interval, int rangeMonths) {
    public enum Interval {
        LIVE, SECOND, MINUTE, HOUR, DAY, WEEK, MONTH;

        public boolean intraday() {
            return this == LIVE || this == SECOND || this == MINUTE || this == HOUR;
        }

        public boolean tickBased() {
            return this == LIVE || this == SECOND;
        }
    }

    public boolean valid() {
        return streamEpoch != null && selectionVersion > 0 && stockCode != null && stockCode.matches("[0-9A-Z]{6}")
                && interval != null && rangeMonths >= 1 && rangeMonths <= 120;
    }
}
