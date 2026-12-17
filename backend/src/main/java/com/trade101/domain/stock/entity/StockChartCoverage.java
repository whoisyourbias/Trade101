package com.trade101.domain.stock.entity;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public record StockChartCoverage(Instant from, Instant through, Kind kind, Instant checkedAt) {
    public enum Kind { COMPLETE, NO_TRADE }

    public StockChartCoverage {
        if (!from.isBefore(through)) {
            throw new IllegalArgumentException("Empty stock chart coverage");
        }
    }

    public static List<Range> missing(Instant from, Instant through, Collection<StockChartCoverage> coverage) {
        if (!from.isBefore(through)) {
            return List.of();
        }
        var missing = new ArrayList<Range>();
        Instant position = from;
        for (var span : coverage.stream().sorted(java.util.Comparator.comparing(StockChartCoverage::from)).toList()) {
            if (!span.from().isBefore(through)) {
                break;
            }
            if (span.through().isAfter(position)) {
                if (position.isBefore(span.from())) {
                    missing.add(new Range(position, span.from()));
                }
                position = span.through();
            }
        }
        if (position.isBefore(through)) {
            missing.add(new Range(position, through));
        }
        return List.copyOf(missing);
    }

    public static Instant coveredSuffixStart(Instant from, Instant through, Collection<StockChartCoverage> coverage) {
        var missing = missing(from, through, coverage);
        return missing.isEmpty() ? from : missing.get(missing.size() - 1).through();
    }

    public record Range(Instant from, Instant through) {}
}
