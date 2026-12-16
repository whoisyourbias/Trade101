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
import java.util.ArrayList;
import java.util.List;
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
            case SECOND, MINUTE, HOUR, DAY -> date;
            case WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case MONTH -> date.withDayOfMonth(1);
        };
    }

    LocalDate end(LocalDate start, Interval interval) {
        return switch (interval) {
            case SECOND, MINUTE, HOUR, DAY -> start;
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

    Optional<ChartWindow> chartWindow(Instant now) {
        var today = now.atZone(KST).toLocalDate();
        if (!known(today)) {
            return Optional.empty();
        }
        var sessions = new ArrayList<Instant>();
        for (var day = today; known(day) && sessions.size() < 5; day = day.minusDays(1)) {
            var open = time(day, "openOverrides", "09:00");
            if (trading(day) && !open.isAfter(now)) {
                sessions.add(0, open);
            }
        }
        if (sessions.size() < 5) {
            return Optional.empty();
        }
        var upcoming = new ArrayList<WindowChange>();
        var validUntil = last.plusDays(1).atStartOfDay(KST).toInstant();
        for (var day = today; known(day); day = day.plusDays(1)) {
            var open = time(day, "openOverrides", "09:00");
            if (!trading(day) || !open.isAfter(now)) {
                continue;
            }
            if (upcoming.size() == 5) {
                validUntil = open;
                break;
            }
            int position = upcoming.size() + 1;
            upcoming.add(new WindowChange(open, position == 5 ? upcoming.get(0).effectiveAt() : sessions.get(position)));
        }
        return Optional.of(new ChartWindow(sessions.get(0), List.copyOf(upcoming), validUntil));
    }

    Optional<Instant> intradayStart(Interval interval, Instant now) {
        if (interval.tickBased()) {
            return chartWindow(now).map(ChartWindow::retentionFrom);
        }
        var today = now.atZone(KST).toLocalDate();
        if (!known(today)) {
            return Optional.empty();
        }
        if (interval == Interval.HOUR) {
            var anniversary = hourlyAnniversary(today);
            if (!known(anniversary)) {
                return Optional.of(anniversary.atStartOfDay(KST).toInstant());
            }
            for (var day = anniversary; known(day); day = day.plusDays(1)) {
                if (trading(day)) {
                    return Optional.of(sessionOpen(day));
                }
            }
            return Optional.empty();
        }
        int sessions = 0;
        for (var day = today; known(day); day = day.minusDays(1)) {
            var open = sessionOpen(day);
            if (trading(day) && !open.isAfter(now) && ++sessions == 20) {
                return Optional.of(open);
            }
        }
        return Optional.empty();
    }

    static LocalDate hourlyAnniversary(LocalDate today) {
        return today.minusYears(1);
    }

    boolean intradayBoundaryKnown(Interval interval, Instant now) {
        var today = now.atZone(KST).toLocalDate();
        return known(today) && (interval != Interval.HOUR || known(hourlyAnniversary(today)));
    }

    Optional<ChartWindow> intradayWindow(Interval interval, Instant now) {
        if (interval.tickBased()) {
            return chartWindow(now);
        }
        return intradayStart(interval, now).map(start -> {
            var today = now.atZone(KST).toLocalDate();
            var changes = new ArrayList<WindowChange>();
            var validUntil = last.plusDays(1).atStartOfDay(KST).toInstant();
            for (var day = today; known(day); day = day.plusDays(1)) {
                if (interval == Interval.MINUTE && !trading(day)) {
                    continue;
                }
                var effectiveAt = interval == Interval.MINUTE ? sessionOpen(day) : day.atStartOfDay(KST).toInstant();
                if (!effectiveAt.isAfter(now)) {
                    continue;
                }
                if (changes.size() == 5) {
                    validUntil = effectiveAt;
                    break;
                }
                intradayStart(interval, effectiveAt).ifPresent(next -> changes.add(new WindowChange(effectiveAt, next)));
            }
            return new ChartWindow(start, List.copyOf(changes), validUntil);
        });
    }

    record ChartWindow(Instant retentionFrom, List<WindowChange> retentionSchedule, Instant validUntil) {}

    record WindowChange(Instant effectiveAt, Instant retentionFrom) {}

    String status(LocalDate bar, Interval interval, Instant now) {
        var today = now.atZone(KST).toLocalDate();
        if (end(start(bar, interval), interval).isBefore(start(today, interval))) {
            return "FINAL";
        }
        return periodClose(bar, interval).map(close -> now.isBefore(close) ? "IN_PROGRESS" : "FINAL")
                .orElse("UNKNOWN");
    }

    Optional<Instant> latestClosedSession(Instant now) {
        var date = now.atZone(KST).toLocalDate();
        for (var day = date; known(day); day = day.minusDays(1)) {
            if (trading(day) && !now.isBefore(close(day).plusSeconds(60))) {
                return Optional.of(close(day));
            }
        }
        return Optional.empty();
    }

    Optional<Instant> nextSessionClose(Instant sessionClose) {
        for (var date = sessionClose.atZone(KST).toLocalDate().plusDays(1); known(date); date = date.plusDays(1)) {
            if (trading(date)) {
                return Optional.of(close(date));
            }
        }
        return Optional.empty();
    }

    Instant sessionOpen(LocalDate date) {
        return time(date, "openOverrides", "09:00");
    }

    boolean closedDay(LocalDate date) {
        return known(date) && !trading(date);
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
