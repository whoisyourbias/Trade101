package com.trade101.domain.stock.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class KrxTradingCalendarTest {
    private final KrxTradingCalendar calendar = new KrxTradingCalendar(new JsonMapper());

    KrxTradingCalendarTest() throws java.io.IOException {}

    @Test
    @DisplayName("성탄절 휴장 주간과 연말 휴장 월간의 정규장 최종 마감을 계산한다")
    void periodClose_usesLastTradingDay_holidayWeekAndYearEnd() {
        // given
        LocalDate christmas = LocalDate.parse("2026-12-25");
        LocalDate yearEnd = LocalDate.parse("2026-12-31");

        // when / then
        assertThat(calendar.periodClose(christmas, Interval.DAY)).isEmpty();
        assertThat(calendar.periodClose(christmas, Interval.WEEK))
                .hasValue(Instant.parse("2026-12-24T06:30:00Z"));
        assertThat(calendar.periodClose(yearEnd, Interval.MONTH))
                .hasValue(Instant.parse("2026-12-30T06:30:00Z"));
    }

    @Test
    @DisplayName("수능일 연장 마감을 사용하며 정규장 일정이 없는 기간은 추정하지 않는다")
    void periodClose_keepsUnknownState_outsideCoverageAndSpecialHours() {
        // given
        LocalDate exam = LocalDate.parse("2026-11-19");
        LocalDate unknown = LocalDate.parse("2027-02-01");

        // when / then
        assertThat(calendar.periodClose(exam, Interval.DAY)).hasValue(Instant.parse("2026-11-19T07:30:00Z"));
        assertThat(calendar.status(unknown, Interval.DAY, Instant.parse("2027-02-01T10:00:00Z"))).isEqualTo("UNKNOWN");
    }
}
