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
        var deadline = CollectionDeadline.after(Duration.ofSeconds(8), System::nanoTime);
        var credential = credentials.getMemberCredential(memberId);
        var cursor = Optional.<String>empty();
        var visited = new HashSet<String>();
        var rows = new TreeMap<LocalDateTime, Row>();
        for (int pageIndex = 0; pageIndex < 8; pageIndex++) {
            if (!current.getAsBoolean()) {
                throw new CancellationException();
            }
            var page = api.get(credential, code, interval, asOf, cursor, deadline);
            var list = page.body().path("result_list");
            if (!list.isArray()) {
                throw KiwoomException.upstream();
            }
            boolean covered = false;
            try {
                for (JsonNode node : list) {
                    LocalDateTime time = LocalDateTime.parse(node.path("cntr_tm").asString(), TRADE_TIME);
                    LocalDate date = time.toLocalDate();
                    covered |= date.isBefore(from);
                    if (!date.isBefore(from) && !date.isAfter(asOf)) {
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
                return rows.descendingMap().values().stream().limit(192)
                        .sorted(java.util.Comparator.comparing(Row::time)).toList();
            }
            if (!visited.add(cursor.orElseThrow()) || deadline.expired()) {
                throw KiwoomException.upstream();
            }
        }
        throw KiwoomException.upstream();
    }

    @Override
    public AdjustedPage adjustedPage(long memberId, String code, Interval interval, LocalDate adjustmentBaseDate,
            LocalDate from, LocalDate through, AdjustedPosition position, BooleanSupplier current) {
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
            return adjustedResult(rows, remaining, cursor, scannedThrough);
        }

        var credential = credentials.getMemberCredential(memberId);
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
                page = api.get(credential, code, interval, adjustmentBaseDate, cursor, deadline);
            } catch (KiwoomException failure) {
                if (cursor.isPresent() && failure.getErrorCode() == ErrorCode.INVALID_INPUT) {
                    throw new StaleAdjustedPosition();
                }
                throw failure;
            }
            var list = page.body().path("result_list");
            if (!list.isArray()) {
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
                return adjustedResult(rows, remaining, cursor, scannedThrough);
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
            Optional<String> cursor, LocalDate scannedThrough) {
        var next = remaining.isEmpty() && cursor.isEmpty() ? Optional.<AdjustedPosition>empty()
                : Optional.of(new AdjustedPosition(cursor, remaining, scannedThrough));
        return new AdjustedPage(List.copyOf(rows.values()), next);
    }

    private BigDecimal price(JsonNode node, String name) {
        return new BigDecimal(node.path(name).asString()).abs();
    }
}
