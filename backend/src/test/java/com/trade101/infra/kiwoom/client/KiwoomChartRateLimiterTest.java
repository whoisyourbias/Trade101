package com.trade101.infra.kiwoom.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class KiwoomChartRateLimiterTest {
    @ParameterizedTest
    @ValueSource(strings = {"ka11079", "ka11080", "ka11081", "ka11082", "ka11083"})
    @DisplayName("정규장 차트 TR은 업무 호출 한도에 등록되고 앱키당 초당 한 번을 허용한다")
    void dispatch_appliesDomesticMockCap_regularChart(String chart) {
        // given
        var ticks = new AtomicLong();
        var limiter = new KiwoomRateLimiter(ticks::get, duration -> ticks.addAndGet(duration.toNanos()));

        // when / then
        assertThat(limiter.dispatch("member-a", chart, Duration.ZERO, () -> "sent")).isEqualTo("sent");
        assertThatThrownBy(() -> limiter.dispatch("member-a", chart, Duration.ZERO, () -> "repeat"))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_RATE_LIMIT));
        assertThat(limiter.dispatch("member-b", chart, Duration.ZERO, () -> "other actor")).isEqualTo("other actor");
        ticks.addAndGet(Duration.ofSeconds(1).toNanos());
        assertThat(limiter.dispatch("member-a", chart, Duration.ZERO, () -> "next window")).isEqualTo("next window");
    }
}
