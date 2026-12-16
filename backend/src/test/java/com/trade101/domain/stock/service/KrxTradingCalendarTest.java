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

    @Test
    @DisplayName("휴장 이후 거래일 개장 전후에 5거래일 하한을 한 거래일 이동한다")
    void chartWindow_movesAtOpening_afterHolidayWeekend() {
        // given
        var before = Instant.parse("2026-12-28T00:00:00Z").minusSeconds(1);
        var opening = before.plusSeconds(1);

        // when
        var oldWindow = calendar.chartWindow(before).orElseThrow();
        var newWindow = calendar.chartWindow(opening).orElseThrow();

        // then
        assertThat(oldWindow.retentionFrom()).isEqualTo(Instant.parse("2026-12-18T00:00:00Z"));
        assertThat(newWindow.retentionFrom()).isEqualTo(Instant.parse("2026-12-21T00:00:00Z"));
        assertThat(oldWindow.retentionSchedule().get(0).retentionFrom()).isEqualTo(newWindow.retentionFrom());
        assertThat(calendar.chartWindow(Instant.parse("2027-02-01T00:00:00Z"))).isEmpty();
    }

    @Test
    @DisplayName("1분봉 하한은 개장 시 최근 20거래일로 이동한다")
    void intradayWindow_countsTwentyTradingDays_atOpening() {
        // given
        var open = Instant.parse("2026-12-15T00:00:00Z");

        // when
        var before = calendar.intradayWindow(Interval.MINUTE, open.minusSeconds(1)).orElseThrow();
        var after = calendar.intradayWindow(Interval.MINUTE, open).orElseThrow();

        // then
        assertThat(before.retentionFrom()).isEqualTo(Instant.parse("2026-11-17T00:00:00Z"));
        assertThat(after.retentionFrom()).isEqualTo(Instant.parse("2026-11-18T00:00:00Z"));
        assertThat(before.retentionSchedule().get(0).effectiveAt()).isEqualTo(open);
        assertThat(before.retentionSchedule().get(0).retentionFrom()).isEqualTo(after.retentionFrom());
    }

    @Test
    @DisplayName("1시간봉 하한은 한국 날짜에서 달력 1년을 뺀다")
    void intradayStart_usesCalendarYear_forHourlyBars() {
        // given
        var midnight = Instant.parse("2026-12-14T15:00:00Z");

        // when / then
        assertThat(calendar.intradayStart(Interval.HOUR, midnight.minusSeconds(1)))
                .hasValue(Instant.parse("2025-12-13T15:00:00Z"));
        assertThat(calendar.intradayStart(Interval.HOUR, midnight))
                .hasValue(Instant.parse("2025-12-14T15:00:00Z"));
    }
    @Test
    @DisplayName("1시간봉의 1년 전 기준일이 휴장이면 다음 거래일 개장을 사용한다")
    void intradayStart_usesNextSessionOpen_whenAnniversaryIsClosed() {
        // given
        var now = Instant.parse("2027-01-01T00:00:00Z");

        // when / then
        assertThat(calendar.intradayStart(Interval.HOUR, now))
                .hasValue(Instant.parse("2026-01-02T01:00:00Z"));
    }
    @Test
    @DisplayName("지원되지 않은 전년 거래일은 개장 경계로 확인하지 않는다")
    void intradayBoundary_leavesUnsupportedAnniversaryUnverified() {
        // given
        var december = Instant.parse("2026-12-15T00:00:00Z");
        var january = Instant.parse("2027-01-01T00:00:00Z");

        // when / then
        assertThat(calendar.intradayBoundaryKnown(Interval.HOUR, december)).isFalse();
        assertThat(calendar.intradayBoundaryKnown(Interval.HOUR, january)).isTrue();
        assertThat(KrxTradingCalendar.hourlyAnniversary(LocalDate.parse("2028-02-29")))
                .isEqualTo(LocalDate.parse("2027-02-28"));
    }
}
