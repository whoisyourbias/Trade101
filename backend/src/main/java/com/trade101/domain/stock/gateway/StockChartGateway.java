package com.trade101.domain.stock.gateway;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

public interface StockChartGateway {
    record SelectionGuard(BooleanSupplier authorized, java.util.concurrent.CountDownLatch invalidated)
            implements BooleanSupplier {
        @Override
        public boolean getAsBoolean() {
            return authorized.getAsBoolean();
        }
    }

    List<Row> load(long memberId, String stockCode, Interval interval, LocalDate from, LocalDate asOf,
            BooleanSupplier current);

    default IntradaySnapshot intradaySnapshot(long memberId, String code, Interval interval, LocalDate from,
            LocalDate asOf, BooleanSupplier current) {
        return new IntradaySnapshot(load(memberId, code, interval, from, asOf, current), false);
    }

    record IntradaySnapshot(List<Row> rows, boolean contiguous, boolean adjustmentReported) {
        public IntradaySnapshot(List<Row> rows, boolean contiguous) {
            this(rows, contiguous, false);
        }
    }

    AdjustedPage adjustedPage(long memberId, String stockCode, Interval interval,
            LocalDate adjustmentBaseDate, LocalDate from, LocalDate through, AdjustedPosition position,
            BooleanSupplier current);

    default TickPage tickPage(long memberId, String stockCode, LocalDateTime from, LocalDateTime before,
            Optional<TickPosition> position, BooleanSupplier current) {
        throw new UnsupportedOperationException();
    }

    default TickPage intradayPage(long memberId, String code, Interval interval, LocalDateTime from,
            LocalDateTime before, Optional<TickPosition> position, BooleanSupplier current) {
        if (interval.tickBased()) {
            return tickPage(memberId, code, from, before, position, current);
        }
        throw new UnsupportedOperationException("Intraday candle pagination is unavailable");
    }

    default TickPage intradayPage(long memberId, String code, Interval interval, LocalDate providerBasis,
            LocalDateTime from, LocalDateTime before, Optional<TickPosition> position, BooleanSupplier current) {
        return intradayPage(memberId, code, interval, from, before, position, current);
    }

    default TickPage maintenanceTicks(String code, LocalDateTime from, LocalDateTime before,
            Optional<TickPosition> position) {
        throw new UnsupportedOperationException();
    }

    default TickPage collectionTickPage(String code, LocalDateTime from, LocalDateTime before,
            Optional<TickPosition> position) {
        return maintenanceTicks(code, from, before, position);
    }

    record TickPage(List<Row> rows, LocalDateTime coveredFrom, LocalDateTime coveredThrough,
                    Optional<TickPosition> next, boolean exhausted, boolean adjustmentReported) {
        public TickPage(List<Row> rows, LocalDateTime coveredFrom, LocalDateTime coveredThrough,
                Optional<TickPosition> next, boolean exhausted) {
            this(rows, coveredFrom, coveredThrough, next, exhausted, false);
        }
    }

    record TickPosition(String cursor, Row pending, LocalDateTime lastSeen, java.util.Set<String> seenKeys,
                        LocalDate baseDate) {
        public TickPosition(String cursor, Row pending, LocalDateTime lastSeen, java.util.Set<String> seenKeys) {
            this(cursor, pending, lastSeen, seenKeys, null);
        }

        public TickPosition {
            seenKeys = java.util.Set.copyOf(seenKeys);
        }
    }

    default AdjustedPage maintenancePage(String stockCode, Interval interval, LocalDate adjustmentBaseDate,
            LocalDate from, LocalDate through, AdjustedPosition position) {
        throw new UnsupportedOperationException();
    }

    final class StaleAdjustedPosition extends RuntimeException {}

    record AdjustedPage(List<Row> rows, Optional<AdjustedPosition> next, LocalDate checkedFrom, boolean exhausted) {
        public AdjustedPage(List<Row> rows, Optional<AdjustedPosition> next) {
            this(rows, next, null, next.isEmpty());
        }
    }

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
