package com.trade101.domain.stock.service;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import java.io.IOException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.Optional;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class KrxTradingCalendar {
    public static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private final JsonNode calendar;
    private final LocalDate first;
    private final LocalDate last;

    public KrxTradingCalendar(ObjectMapper mapper) throws IOException {
        try (var input = new ClassPathResource("market/krx-trading-calendar.json").getInputStream()) {
            calendar = mapper.readTree(input);
        }
        first = LocalDate.parse(calendar.path("first").asString());
        last = LocalDate.parse(calendar.path("last").asString());
    }

    LocalDate start(LocalDate date, Interval interval) {
        return switch (interval) {
            case LIVE, SECOND, MINUTE, HOUR, DAY -> date;
            case WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case MONTH -> date.withDayOfMonth(1);
        };
    }

    LocalDate end(LocalDate start, Interval interval) {
        return switch (interval) {
            case LIVE, SECOND, MINUTE, HOUR, DAY -> start;
            case WEEK -> start.plusDays(6);
            case MONTH -> YearMonth.from(start).atEndOfMonth();
        };
    }

    Optional<Instant> periodClose(LocalDate date, Interval interval) {
        var start = start(date, interval);
        var end = end(start, interval);
        if (!known(start) || !known(end)) {
            return Optional.empty();
        }
        for (var day = end; !day.isBefore(start); day = day.minusDays(1)) {
            if (trading(day)) {
                return Optional.of(close(day));
            }
        }
        return Optional.empty();
    }

    boolean open(Instant now) {
        var day = now.atZone(KST).toLocalDate();
        return known(day) && trading(day)
                && !now.isBefore(time(day, "openOverrides", "09:00")) && now.isBefore(close(day));
    }

    String status(LocalDate bar, Interval interval, Instant now) {
        var today = now.atZone(KST).toLocalDate();
        if (end(start(bar, interval), interval).isBefore(start(today, interval))) {
            return "FINAL";
        }
        return periodClose(bar, interval).map(close -> now.isBefore(close) ? "IN_PROGRESS" : "FINAL")
                .orElse("UNKNOWN");
    }

    private boolean known(LocalDate day) {
        return !day.isBefore(first) && !day.isAfter(last);
    }

    private boolean trading(LocalDate day) {
        if (day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY) {
            return false;
        }
        for (var closed : calendar.path("closed")) {
            if (day.toString().equals(closed.asString())) {
                return false;
            }
        }
        return true;
    }

    private Instant close(LocalDate day) {
        return time(day, "closeOverrides", "15:30");
    }

    private Instant time(LocalDate day, String overrides, String fallback) {
        var time = LocalTime.parse(calendar.path(overrides).path(day.toString()).asString(fallback));
        return day.atTime(time).atZone(KST).toInstant();
    }
}
