package com.trade101.domain.stock.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ChartRefreshScheduleTest {
    private final Instant close = Instant.parse("2026-12-14T06:30:00Z");

    @Test
    @DisplayName("마감 직후 확인에 성공해도 60초 후 한 번 더 조회한다")
    void start_rechecksFinalBar_sixtySecondsAfterClose() {
        // given
        var schedule = new ChartRefreshSchedule();
        assertThat(schedule.start(close.minusSeconds(90), true, close)).isTrue();
        schedule.finish(close.minusSeconds(89), true);
        assertThat(schedule.start(close, false, close)).isTrue();
        schedule.finish(close.plusSeconds(1), true);

        // when / then
        assertThat(schedule.start(close.plusSeconds(59), false, close)).isFalse();
        assertThat(schedule.start(close.plusSeconds(60), false, close)).isTrue();
        assertThat(schedule.start(close.plusSeconds(61), false, close)).isFalse();
        schedule.finish(close.plusSeconds(62), true);
        assertThat(schedule.start(close.plusSeconds(180), false, close)).isFalse();
    }

    @Test
    @DisplayName("마감 60초 뒤 처음 연 차트도 조회 실패 후 최종 확인을 다시 시도한다")
    void start_retriesFirstView_afterCloseFollowupFailure() {
        // given
        var schedule = new ChartRefreshSchedule();
        assertThat(schedule.start(close.plusSeconds(60), false, close)).isTrue();
        schedule.finish(close.plusSeconds(60), false);

        // when / then
        assertThat(schedule.start(close.plusSeconds(74), false, close)).isFalse();
        assertThat(schedule.start(close.plusSeconds(75), false, close)).isTrue();
        schedule.finish(close.plusSeconds(76), true);
        assertThat(schedule.start(close.plusSeconds(180), false, close)).isFalse();
    }

    @Test
    @DisplayName("장중에는 체결 후 15초 간격과 무신호 60초 확인을 적용한다")
    void start_limitsRequests_activeSession() {
        // given
        var schedule = new ChartRefreshSchedule();
        var now = close.minusSeconds(300);
        assertThat(schedule.start(now, true, close)).isTrue();
        schedule.finish(now.plusSeconds(1), true);
        schedule.trade();

        // when / then
        assertThat(schedule.start(now.plusSeconds(14), true, close)).isFalse();
        assertThat(schedule.start(now.plusSeconds(15), true, close)).isTrue();
        schedule.finish(now.plusSeconds(16), true);
        assertThat(schedule.start(now.plusSeconds(75), true, close)).isFalse();
        assertThat(schedule.start(now.plusSeconds(76), true, close)).isTrue();
    }

    @Test
    @DisplayName("마감 후 실패한 재확인은 세 번만 추가 시도한다")
    void start_stopsRetries_fourFailedFollowups() {
        // given
        var schedule = new ChartRefreshSchedule();
        schedule.start(close.minusSeconds(60), true, close);
        schedule.finish(close.minusSeconds(59), true);
        schedule.start(close, false, close);
        schedule.finish(close.plusSeconds(1), true);

        // when
        for (long second : new long[]{60, 75, 105, 165}) {
            assertThat(schedule.start(close.plusSeconds(second), false, close)).isTrue();
            schedule.finish(close.plusSeconds(second), false);
        }

        // then
        assertThat(schedule.start(close.plusSeconds(500), false, close)).isFalse();
    }
}
