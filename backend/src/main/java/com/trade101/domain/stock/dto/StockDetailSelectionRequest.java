package com.trade101.domain.stock.dto;

import java.util.UUID;

public record StockDetailSelectionRequest(UUID streamEpoch, long selectionVersion, String stockCode,
        Interval interval, int rangeMonths) {
    public enum Interval { DAY, WEEK, MONTH }

    public boolean valid() {
        return streamEpoch != null && selectionVersion > 0 && stockCode != null && stockCode.matches("[0-9A-Z]{6}")
                && interval != null && switch (interval) {
                    case DAY -> rangeMonths == 1 || rangeMonths == 3 || rangeMonths == 6;
                    case WEEK, MONTH -> rangeMonths == 3 || rangeMonths == 6 || rangeMonths == 12;
                };
    }
}
