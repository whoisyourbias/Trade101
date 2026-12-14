package com.trade101.infra.kiwoom.config;

import com.trade101.domain.stock.service.MarketSessionService;
import com.trade101.domain.stock.service.MarketSessionService.Day;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public final class MarketCalendarProperties implements MarketSessionService.Calendar {
    private record Entry(LocalDate date, Boolean closed, LocalTime open, LocalTime close) {}
    private record Schedule(String source, LocalDate verifiedAt, LocalDate from, LocalDate to, List<Entry> days) {}

    private final String directory;
    private int year;
    private Map<LocalDate, Day> days = Map.of();

    public MarketCalendarProperties(@Value("${trade101.kiwoom.market-calendar-dir:}") String directory) {
        this.directory = directory;
    }

    @Override
    public synchronized Day day(LocalDate date) {
        if (directory.isBlank()) {
            return null;
        }
        if (year != date.getYear()) {
            year = date.getYear();
            try {
                days = load(Path.of(directory, "krx-" + year + ".json"));
            } catch (IOException | RuntimeException unavailable) {
                days = Map.of();
                LoggerFactory.getLogger(getClass()).warn("{}년 거래일 일정 확인 불가", year);
            }
        }
        return days.get(date);
    }

    private Map<LocalDate, Day> load(Path file) throws IOException {
        var schedule = JsonMapper.builder().build().readValue(Files.readString(file), Schedule.class);
        if (schedule.source().isBlank() || schedule.verifiedAt() == null || schedule.from().getYear() != year
                || schedule.to().getYear() != year || schedule.from().isAfter(schedule.to())) {
            throw new IllegalArgumentException("Invalid schedule metadata");
        }
        var result = new HashMap<LocalDate, Day>();
        for (var entry : schedule.days()) {
            if (entry.date().isBefore(schedule.from()) || entry.date().isAfter(schedule.to())
                    || result.put(entry.date(), new Day(entry.closed(), entry.open(), entry.close())) != null) {
                throw new IllegalArgumentException("Invalid schedule date");
            }
        }
        return Map.copyOf(result);
    }
}
