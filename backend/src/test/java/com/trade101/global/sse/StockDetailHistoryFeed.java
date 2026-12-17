package com.trade101.global.sse;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.domain.stock.gateway.StockChartGateway.Row;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

final class StockDetailHistoryFeed {
    public static final List<String> CODES = List.of("005930", "000660");
    public static final List<LocalDate> SESSIONS = List.of("2026-12-09", "2026-12-10", "2026-12-11", "2026-12-14",
            "2026-12-15").stream().map(LocalDate::parse).toList();
    public static final ZoneId KST = ZoneId.of("Asia/Seoul");
    public static final Instant NOW = SESSIONS.get(4).atTime(10, 0).atZone(KST).toInstant();

    public List<Row> seconds(String code) {
        return SESSIONS.stream().flatMap(date -> IntStream.range(0, 240)
                .mapToObj(offset -> row(code, date.atTime(9, 56).plusSeconds(offset), offset))).toList();
    }

    public List<Row> intraday(String code, Interval interval, LocalDate from, LocalDate through) {
        return seconds(code).stream()
                .filter(row -> !row.date().isBefore(from) && !row.date().isAfter(through))
                .filter(row -> interval.tickBased() || row.time().getSecond() == 0)
                .sorted(Comparator.comparing(Row::time).reversed()).limit(192).toList();
    }

    public List<Row> dated(String code, LocalDate from, LocalDate through) {
        return SESSIONS.stream().filter(date -> !date.isBefore(from) && !date.isAfter(through))
                .map(date -> new Row(date, BigDecimal.valueOf(100), BigDecimal.valueOf(105), BigDecimal.valueOf(95),
                        BigDecimal.valueOf(CODES.get(0).equals(code) ? 100 : 103), 1000)).toList();
    }

    private Row row(String code, LocalDateTime time, int offset) {
        long price = (CODES.get(0).equals(code) ? 65_000 : 95_000) + offset;
        var value = BigDecimal.valueOf(price);
        return new Row(time.toLocalDate(), value, value, value, value, 2, time);
    }
}
