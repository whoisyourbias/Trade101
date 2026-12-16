package com.trade101.infra.kiwoom.adapter;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.domain.stock.gateway.StockChartGateway;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.time.CollectionDeadline;
import com.trade101.infra.kiwoom.api.stock.KiwoomStockChartApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.error.KiwoomException;
import com.trade101.infra.kiwoom.client.KiwoomPage;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public class KiwoomStockChartAdapter implements StockChartGateway {
    private static final DateTimeFormatter TRADE_TIME = DateTimeFormatter.ofPattern("uuuuMMddHHmmss");
    private final KiwoomStockChartApi api;
    private final KiwoomCredentialProvider credentials;

    public KiwoomStockChartAdapter(KiwoomStockChartApi api, KiwoomCredentialProvider credentials) {
        this.api = api;
        this.credentials = credentials;
    }

    @Override
    public List<Row> load(long memberId, String code, Interval interval, LocalDate from, LocalDate asOf,
            BooleanSupplier current) {
        if (!interval.intraday()) {
            return adjustedPage(memberId, code, interval, asOf, periodStart(from, interval), asOf,
                    AdjustedPosition.start(), current).rows();
        }
        var snapshot = intradaySnapshot(memberId, code, interval, from, asOf, current);
        return snapshot.rows().stream().skip(Math.max(0, snapshot.rows().size() - 192)).toList();
    }

    @Override
    public IntradaySnapshot intradaySnapshot(long memberId, String code, Interval interval, LocalDate from,
            LocalDate asOf, BooleanSupplier current) {
        var deadline = CollectionDeadline.after(Duration.ofSeconds(8), System::nanoTime);
        var credential = credentials.getMemberCredential(memberId);
        var cursor = Optional.<String>empty();
        var visited = new HashSet<String>();
        var rows = new TreeMap<LocalDateTime, Row>();
        LocalDateTime previous = null;
        boolean adjustmentReported = false;
        for (int pageIndex = 0; pageIndex < 8; pageIndex++) {
            if (!current.getAsBoolean()) {
                throw new CancellationException();
            }
            var page = api.get(credential, code, interval, asOf, cursor, deadline, current);
            var list = page.body().path("result_list");
            if (!list.isArray()) {
                throw KiwoomException.upstream();
            }
            boolean covered = false;
            try {
                for (JsonNode node : list) {
                    LocalDateTime time = LocalDateTime.parse(node.path("cntr_tm").asString(), TRADE_TIME);
                    if (previous != null && time.isAfter(previous)) {
                        throw KiwoomException.upstream();
                    }
                    previous = time;
                    LocalDate date = time.toLocalDate();
                    covered |= date.isBefore(from);
                    if (!date.isBefore(from) && !date.isAfter(asOf)) {
                        adjustmentReported |= !interval.tickBased() && adjustmentReported(node);
                        long volume = new BigDecimal(node.path("trde_qty").asString()).longValueExact();
                        if (volume < 0) {
                            throw KiwoomException.upstream();
                        }
                        if (volume > 0) {
                            var row = new Row(date, price(node, "open_pric"), price(node, "high_pric"),
                                    price(node, "low_pric"), price(node, "cur_prc"), volume, time);
                            if (interval.tickBased()) {
                                // 공급자 응답은 최신 체결부터 제공한다. 동일 초 봉의 시가는 더 오래된 체결이다.
                                rows.merge(time, row, (newer, older) -> new Row(date, older.open(),
                                        newer.high().max(older.high()), newer.low().min(older.low()), newer.close(),
                                        Math.addExact(newer.volume(), older.volume()), time));
                            } else {
                                rows.putIfAbsent(time, row);
                            }
                        }
                    }
                }
            } catch (IllegalArgumentException | ArithmeticException | java.time.DateTimeException error) {
                throw KiwoomException.upstream();
            }
            cursor = page.nextKey();
            if (covered || cursor.isEmpty() || rows.size() >= 192) {
                return new IntradaySnapshot(List.copyOf(rows.values()), !interval.tickBased(), adjustmentReported);
            }
            if (!visited.add(cursor.orElseThrow()) || deadline.expired()) {
                throw KiwoomException.upstream();
            }
        }
        throw KiwoomException.upstream();
    }

    @Override
    public TickPage tickPage(long memberId, String code, LocalDateTime from, LocalDateTime before,
            Optional<TickPosition> position, BooleanSupplier current) {
        return tickPage(code, Interval.SECOND, from, before, position, current, credentials.getMemberCredential(memberId), 192);
    }

    @Override
    public TickPage maintenanceTicks(String code, LocalDateTime from, LocalDateTime before,
            Optional<TickPosition> position) {
        return tickPage(code, Interval.SECOND, from, before, position, () -> true, credentials.getServiceCredential(), 192);
    }

    @Override
    public TickPage intradayPage(long memberId, String code, Interval interval, LocalDateTime from,
            LocalDateTime before, Optional<TickPosition> position, BooleanSupplier current) {
        if (!interval.intraday()) {
            throw new IllegalArgumentException("Expected an intraday chart interval");
        }
        var sourceInterval = interval.tickBased() ? Interval.SECOND : interval;
        // 탐색은 확정된 봉이 생긴 첫 응답을 보내고 미완성 경계 봉만 다음 위치에 보류한다.
        return tickPage(code, sourceInterval, from, before, position, current, credentials.getMemberCredential(memberId), 1);
    }

    @Override
    public TickPage collectionTickPage(String code, LocalDateTime from, LocalDateTime before,
            Optional<TickPosition> position) {
        return tickPage(code, Interval.SECOND, from, before, position, () -> true,
                credentials.getServiceCredential(), 1, 1);
    }

    @Override
    public TickPage intradayPage(long memberId, String code, Interval interval, LocalDate providerBasis,
            LocalDateTime from, LocalDateTime before, Optional<TickPosition> position, BooleanSupplier current) {
        return tickPage(code, interval, from, before, position.filter(p -> providerBasis.equals(p.baseDate())),
                current, credentials.getMemberCredential(memberId), 1, 8, providerBasis);
    }

    private TickPage tickPage(String code, Interval interval, LocalDateTime from, LocalDateTime before, Optional<TickPosition> position,
            BooleanSupplier current, com.trade101.infra.kiwoom.auth.KiwoomCredential credential, int minimumRows) {
        return tickPage(code, interval, from, before, position, current, credential, minimumRows, 8);
    }

    private TickPage tickPage(String code, Interval interval, LocalDateTime from, LocalDateTime before, Optional<TickPosition> position,
            BooleanSupplier current, com.trade101.infra.kiwoom.auth.KiwoomCredential credential, int minimumRows, int maximumPages) {
        return tickPage(code, interval, from, before, position, current, credential, minimumRows, maximumPages,
                before.toLocalDate());
    }

    private TickPage tickPage(String code, Interval interval, LocalDateTime from, LocalDateTime before, Optional<TickPosition> position,
            BooleanSupplier current, com.trade101.infra.kiwoom.auth.KiwoomCredential credential, int minimumRows, int maximumPages, LocalDate requestBasis) {
        var deadline = CollectionDeadline.after(Duration.ofSeconds(8), System::nanoTime);
        var baseDate = position.map(TickPosition::baseDate).orElse(requestBasis);
        var cursor = position.map(TickPosition::cursor);
        var pending = position.map(TickPosition::pending).orElse(null);
        var previous = position.map(TickPosition::lastSeen).orElse(null);
        var visited = new HashSet<>(position.map(TickPosition::seenKeys).orElse(java.util.Set.of()));
        var rows = new ArrayList<Row>();
        LocalDateTime through = null;
        LocalDateTime floor = null;
        boolean exhausted = false;
        boolean adjustmentReported = false;
        for (int index = 0; index < maximumPages && !deadline.expired(); index++) {
            if (!current.getAsBoolean()) {
                throw new CancellationException();
            }
            KiwoomPage page;
            try {
                page = api.get(credential, code, interval, baseDate, cursor, deadline, current);
            } catch (KiwoomException failure) {
                if (index == 0 || failure.getErrorCode() != ErrorCode.KIWOOM_RATE_LIMIT
                        && failure.getErrorCode() != ErrorCode.KIWOOM_UPSTREAM_ERROR) {
                    throw failure;
                }
                break;
            }
            var list = page.body().path("result_list");
            if (!list.isArray() || list.isEmpty() && page.nextKey().isPresent()
                    || page.nextKey().isEmpty() && !page.confirmedEnd()) {
                throw KiwoomException.upstream();
            }
            for (JsonNode node : list) {
                var time = LocalDateTime.parse(node.path("cntr_tm").asString(), TRADE_TIME);
                if (previous != null && time.isAfter(previous)) {
                    throw KiwoomException.upstream();
                }
                if (pending != null && !pending.time().equals(time)) {
                    if (pending.time().isBefore(before) && !pending.time().isBefore(from)) {
                        rows.add(pending);
                    }
                    pending = null;
                }
                if (time.isBefore(before)) {
                    if (through == null) {
                        through = previous != null && previous.isBefore(before) ? previous.plusSeconds(1) : before;
                    }
                    floor = time;
                }
                previous = time;
                if (time.isBefore(from)) {
                    break;
                }
                if (!time.isBefore(before)) {
                    continue;
                }
                adjustmentReported |= !interval.tickBased() && adjustmentReported(node);
                long volume = new BigDecimal(node.path("trde_qty").asString()).longValueExact();
                if (volume < 0) {
                    throw KiwoomException.upstream();
                }
                if (volume > 0) {
                    var row = new Row(time.toLocalDate(), price(node, "open_pric"), price(node, "high_pric"),
                            price(node, "low_pric"), price(node, "cur_prc"), volume, time);
                    if (pending == null) {
                        pending = row;
                    } else if (interval.tickBased()) {
                        pending = new Row(row.date(), row.open(), pending.high().max(row.high()),
                                pending.low().min(row.low()), pending.close(), Math.addExact(pending.volume(), row.volume()), time);
                    }
                }
            }
            if (floor != null && floor.isBefore(from)) {
                return new TickPage(List.copyOf(rows), from, through, Optional.empty(), false, adjustmentReported);
            }
            cursor = page.nextKey();
            if (cursor.isEmpty()) {
                if (pending != null && pending.time().isBefore(before) && !pending.time().isBefore(from)) {
                    rows.add(pending);
                    if (floor == null) {
                        floor = pending.time();
                        through = pending.time().plusSeconds(1);
                    }
                }
                exhausted = true;
                break;
            }
            if (!visited.add(cursor.orElseThrow())) {
                throw KiwoomException.upstream();
            }
            if (rows.size() >= minimumRows) {
                break;
            }
        }
        if (floor != null && !exhausted) {
            floor = floor.plusSeconds(1);
        }
        var next = exhausted || cursor.isEmpty() ? Optional.<TickPosition>empty()
                : Optional.of(new TickPosition(cursor.orElseThrow(), pending, previous, visited, baseDate));
        return new TickPage(List.copyOf(rows), floor, through, next, exhausted, adjustmentReported);
    }

    @Override
    public AdjustedPage adjustedPage(long memberId, String code, Interval interval, LocalDate adjustmentBaseDate,
            LocalDate from, LocalDate through, AdjustedPosition position, BooleanSupplier current) {
        return adjustedPage(code, interval, adjustmentBaseDate, from, through, position, current,
                () -> credentials.getMemberCredential(memberId));
    }

    @Override
    public AdjustedPage maintenancePage(String code, Interval interval, LocalDate adjustmentBaseDate,
            LocalDate from, LocalDate through, AdjustedPosition position) {
        return adjustedPage(code, interval, adjustmentBaseDate, from, through, position, () -> true,
                credentials::getServiceCredential);
    }

    private AdjustedPage adjustedPage(String code, Interval interval, LocalDate adjustmentBaseDate,
            LocalDate from, LocalDate through, AdjustedPosition position, BooleanSupplier current,
            java.util.function.Supplier<com.trade101.infra.kiwoom.auth.KiwoomCredential> loadCredential) {
        if (interval.intraday() || through.isAfter(adjustmentBaseDate)) {
            throw new IllegalArgumentException("Expected a date chart window within the adjustment date");
        }
        var deadline = CollectionDeadline.after(Duration.ofSeconds(8), System::nanoTime);
        var rows = new TreeMap<LocalDate, Row>();
        var remaining = new ArrayList<Row>();
        collectWindow(position.remaining(), interval, from, through, rows, remaining);
        var cursor = position.nextKey();
        var scannedThrough = position.scannedThrough();
        if (covered(scannedThrough, interval, from) || scannedThrough != null && cursor.isEmpty()) {
            return adjustedResult(rows, remaining, cursor, scannedThrough, interval, from, through);
        }

        var credential = loadCredential.get();
        var visited = new HashSet<String>();
        cursor.ifPresent(visited::add);
        for (int pageIndex = 0; pageIndex < 8; pageIndex++) {
            if (!current.getAsBoolean()) {
                throw new CancellationException();
            }
            if (deadline.expired()) {
                throw KiwoomException.upstream();
            }
            KiwoomPage page;
            try {
                page = api.get(credential, code, interval, adjustmentBaseDate, cursor, deadline, current);
            } catch (KiwoomException failure) {
                if (cursor.isPresent() && failure.getErrorCode() == ErrorCode.INVALID_INPUT) {
                    throw new StaleAdjustedPosition();
                }
                throw failure;
            }
            var list = page.body().path("result_list");
            if (!list.isArray() || page.nextKey().isEmpty() && !page.confirmedEnd()) {
                throw KiwoomException.upstream();
            }
            var batch = new ArrayList<Row>();
            LocalDate oldest = null;
            try {
                for (JsonNode node : list) {
                    LocalDate date = LocalDate.parse(node.path("dt").asString(), DateTimeFormatter.BASIC_ISO_DATE);
                    if (periodStart(date, interval).isAfter(adjustmentBaseDate)
                            || oldest != null && date.isAfter(oldest)) {
                        throw KiwoomException.upstream();
                    }
                    oldest = date;
                    if (scannedThrough != null && !date.isBefore(scannedThrough)) {
                        continue;
                    }
                    long volume = new BigDecimal(node.path("trde_qty").asString()).longValueExact();
                    if (volume < 0) {
                        throw KiwoomException.upstream();
                    }
                    if (volume > 0) {
                        batch.add(new Row(date, price(node, "open_pric"), price(node, "high_pric"),
                                price(node, "low_pric"), price(node, "cur_prc"), volume));
                    }
                }
            } catch (IllegalArgumentException | ArithmeticException | java.time.DateTimeException error) {
                throw KiwoomException.upstream();
            }
            cursor = page.nextKey();
            if (cursor.isPresent() && (oldest == null || scannedThrough != null && !oldest.isBefore(scannedThrough)
                    || !visited.add(cursor.orElseThrow()))) {
                throw KiwoomException.upstream();
            }
            if (oldest != null && (scannedThrough == null || oldest.isBefore(scannedThrough))) {
                scannedThrough = oldest;
            }
            collectWindow(batch, interval, from, through, rows, remaining);
            if (covered(scannedThrough, interval, from) || cursor.isEmpty()) {
                return adjustedResult(rows, remaining, cursor, scannedThrough, interval, from, through);
            }
        }
        throw KiwoomException.upstream();
    }

    private static boolean covered(LocalDate scannedThrough, Interval interval, LocalDate from) {
        return scannedThrough != null && !periodStart(scannedThrough, interval).isAfter(from);
    }

    private static void collectWindow(List<Row> source, Interval interval, LocalDate from, LocalDate through,
            TreeMap<LocalDate, Row> rows, List<Row> remaining) {
        for (var row : source) {
            LocalDate bucket = periodStart(row.date(), interval);
            if (bucket.isBefore(from)) {
                remaining.add(row);
            } else if (!bucket.isAfter(through)) {
                rows.putIfAbsent(bucket, row);
            }
        }
    }

    private static LocalDate periodStart(LocalDate date, Interval interval) {
        return switch (interval) {
            case WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case MONTH -> date.withDayOfMonth(1);
            default -> date;
        };
    }

    private static AdjustedPage adjustedResult(TreeMap<LocalDate, Row> rows, List<Row> remaining,
            Optional<String> cursor, LocalDate scannedThrough, Interval interval, LocalDate from, LocalDate through) {
        var next = remaining.isEmpty() && cursor.isEmpty() ? Optional.<AdjustedPosition>empty()
                : Optional.of(new AdjustedPosition(cursor, remaining, scannedThrough));
        LocalDate checkedFrom = scannedThrough == null ? null : periodStart(scannedThrough, interval);
        if (checkedFrom != null && checkedFrom.isBefore(from)) {
            checkedFrom = from;
        }
        if (checkedFrom != null && checkedFrom.isAfter(through)) {
            checkedFrom = null;
        }
        return new AdjustedPage(List.copyOf(rows.values()), next, checkedFrom, next.isEmpty());
    }

    private static boolean adjustmentReported(JsonNode node) {
        var type = node.path("upd_stkpc_tp").asText("").trim();
        var ratio = node.path("upd_rt").asText("").trim();
        try {
            return !type.isEmpty() && new BigDecimal(type).signum() != 0
                    || !ratio.isEmpty() && new BigDecimal(ratio).signum() != 0;
        } catch (NumberFormatException unknown) {
            return true;
        }
    }

    private BigDecimal price(JsonNode node, String name) {
        return new BigDecimal(node.path(name).asString()).abs();
    }
}
