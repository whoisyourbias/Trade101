package com.trade101.infra.kiwoom.adapter;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.domain.stock.gateway.StockChartGateway;
import com.trade101.global.time.CollectionDeadline;
import com.trade101.infra.kiwoom.api.stock.KiwoomStockChartApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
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
        return history(memberId, code, interval, from, asOf, current).rows();
    }

    @Override
    public Window history(long memberId, String code, Interval interval, LocalDate from, LocalDate asOf,
            BooleanSupplier current) {
        var deadline = CollectionDeadline.after(Duration.ofSeconds(8), System::nanoTime);
        var credential = credentials.getMemberCredential(memberId);
        var cursor = Optional.<String>empty();
        var visited = new HashSet<String>();
        var rows = new TreeMap<LocalDateTime, Row>();
        LocalDate lower = switch (interval) {
            case LIVE, SECOND, MINUTE, HOUR, DAY -> from;
            case WEEK -> from.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case MONTH -> from.withDayOfMonth(1);
        };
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
            boolean foundEarlier = false;
            try {
                for (JsonNode node : list) {
                    LocalDateTime time = interval.intraday()
                            ? LocalDateTime.parse(node.path("cntr_tm").asString(), TRADE_TIME)
                            : LocalDate.parse(node.path("dt").asString(), DateTimeFormatter.BASIC_ISO_DATE).atStartOfDay();
                    LocalDate date = time.toLocalDate();
                    foundEarlier |= date.isBefore(lower);
                    if (foundEarlier || !interval.intraday() && date.equals(lower)) {
                        covered = true;
                    }
                    if (!date.isBefore(lower) && !date.isAfter(asOf)) {
                        long volume = new BigDecimal(node.path("trde_qty").asString()).longValueExact();
                        if (volume < 0) {
                            throw KiwoomException.upstream();
                        }
                        if (volume > 0) {
                            var row = new Row(date, price(node, "open_pric"), price(node, "high_pric"),
                                    price(node, "low_pric"), price(node, "cur_prc"), volume, interval.intraday() ? time : null);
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
            if (covered || cursor.isEmpty() || interval.intraday() && rows.size() >= 192) {
                var result = interval.intraday() ? rows.descendingMap().values().stream().limit(192)
                        .sorted(java.util.Comparator.comparing(Row::time)).toList() : List.copyOf(rows.values());
                return new Window(result, foundEarlier || cursor.isPresent());
            }
            if (!visited.add(cursor.orElseThrow()) || deadline.expired()) {
                throw KiwoomException.upstream();
            }
        }
        throw KiwoomException.upstream();
    }

    private BigDecimal price(JsonNode node, String name) {
        return new BigDecimal(node.path(name).asString()).abs();
    }
}
