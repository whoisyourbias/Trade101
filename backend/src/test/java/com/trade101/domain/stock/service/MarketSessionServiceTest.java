package com.trade101.domain.stock.service;

import com.trade101.infra.kiwoom.config.MarketCalendarProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class MarketSessionServiceTest {
    @Test
    @DisplayName("특별장 일정에 개장 신호를 우선하고 다음 경계와 휴장일에 마감한다")
    void status_prefersSignal_specialSession(@TempDir Path dir) throws Exception {
        // given
        Files.writeString(dir.resolve("krx-2026.json"), """
                {"source":"KRX test","verifiedAt":"2026-01-01","from":"2026-01-02","to":"2026-01-03",
                 "days":[{"date":"2026-01-02","closed":false,"open":"10:00","close":"15:30"},
                         {"date":"2026-01-03","closed":true}]}
                """);
        var service = new MarketSessionService(new MarketCalendarProperties(dir.toString()));
        var now = Instant.parse("2026-01-02T00:30:00Z");
        var before = service.status(now);

        // when
        service.signal("3", now);
        service.signal("a", now);

        // then
        assertEquals("CLOSED", before);
        assertEquals("OPEN", service.status(now));
        assertEquals("CLOSED", service.status(now.plusSeconds(21600)));
        assertEquals("CLOSED", service.status(now.plusSeconds(86400)));
        assertEquals("UNKNOWN", service.status(now.plusSeconds(172800)));
    }
}
