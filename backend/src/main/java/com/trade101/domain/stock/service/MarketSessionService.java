package com.trade101.domain.stock.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import org.springframework.stereotype.Service;

@Service
public final class MarketSessionService {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    public interface Calendar {
        Day day(LocalDate date);
    }

    public record Day(boolean closed, LocalTime open, LocalTime close) {
        public Day {
            if (closed ? open != null || close != null : open == null || close == null || !open.isBefore(close)) {
                throw new IllegalArgumentException("Invalid market hours");
            }
        }

        String status(LocalTime time) {
            return closed || time.isBefore(open) || !time.isBefore(close) ? "CLOSED" : "OPEN";
        }
    }

    private final Calendar calendar;
    private Instant observed;
    private String signalStatus;

    public MarketSessionService(Calendar calendar) {
        this.calendar = calendar;
    }

    public synchronized void reset() {
        observed = null;
    }

    public synchronized void signal(String code, Instant at) {
        String next = switch (code) {
            case "2", "3" -> "OPEN";
            case "0", "4", "8", "9" -> "CLOSED";
            default -> null;
        };
        if (next != null && (observed == null || !at.isBefore(observed))) {
            var date = at.atZone(SEOUL);
            Day day = calendar.day(date.toLocalDate());
            if (day != null && !next.equals(day.status(date.toLocalTime())) && !next.equals(signalStatus)) {
                org.slf4j.LoggerFactory.getLogger(MarketSessionService.class)
                        .warn("정규장 신호와 일정 불일치, 날짜 {}", date.toLocalDate());
            }
            signalStatus = next;
            observed = at;
        }
    }

    public synchronized String status(Instant at) {
        var now = at.atZone(SEOUL);
        var day = calendar.day(now.toLocalDate());
        if (observed != null && observed.atZone(SEOUL).toLocalDate().equals(now.toLocalDate())) {
            if (day == null || day.closed()) {
                return signalStatus;
            }
            var before = observed.atZone(SEOUL).toLocalTime();
            var boundary = before.isBefore(day.open()) ? day.open() : day.close();
            if (!before.isBefore(day.close()) || now.toLocalTime().isBefore(boundary)) {
                return signalStatus;
            }
        }
        return day == null ? "UNKNOWN" : day.status(now.toLocalTime());
    }
}
