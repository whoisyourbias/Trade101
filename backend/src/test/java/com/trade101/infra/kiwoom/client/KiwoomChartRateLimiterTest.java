package com.trade101.infra.kiwoom.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class KiwoomChartRateLimiterTest {
    @ParameterizedTest
    @ValueSource(strings = {"ka11079", "ka11080", "ka11081", "ka11082", "ka11083"})
    @DisplayName("선택이 끝나면 제한 대기를 깨우고 기존 전송의 제한 창을 유지한다")
    void dispatch_releasesWorker_whenSelectionEndsDuringWait(String chart) throws Exception {
        // given
        var limiter = new KiwoomRateLimiter();
        var waiting = new CountDownLatch(1);
        var ended = new CountDownLatch(1) {
            @Override
            public boolean await(long timeout, TimeUnit unit) throws InterruptedException {
                waiting.countDown();
                return super.await(timeout, unit);
            }
        };
        var sent = new AtomicLong();
        var check = new KiwoomRateLimiter.CancellableCheck(() -> {}, ended);
        var executor = Executors.newSingleThreadExecutor();
        try {
            limiter.dispatch("member", chart, Duration.ofSeconds(1), sent::incrementAndGet);
            var pending = executor.submit(() -> limiter.dispatch("member", chart, Duration.ofSeconds(2),
                    null, check, sent::incrementAndGet));
            assertThat(waiting.await(1, TimeUnit.SECONDS)).isTrue();

            // when
            ended.countDown();

            // then
            assertThatThrownBy(() -> pending.get(500, TimeUnit.MILLISECONDS)).hasCauseInstanceOf(CancellationException.class);
            assertThatThrownBy(() -> limiter.dispatch("member", chart, Duration.ofMillis(10), sent::incrementAndGet))
                    .isInstanceOfSatisfying(BusinessException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_RATE_LIMIT));
            assertThat(sent).hasValue(1);
        } finally {
            executor.shutdownNow();
        }
    }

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
