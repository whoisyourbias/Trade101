package com.trade101.domain.member.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MemberRateLimiterTest {
    private final Clock clock = mock(Clock.class);
    private final MemberRateLimiter limits = new MemberRateLimiter(clock, 60, 2, 20, 2, 20, 2);

    @Test
    @DisplayName("메일은 재요청 간격과 이메일별 시간 한도가 풀리는 시점부터 다시 요청할 수 있다")
    void mail_allowsRetryAtWindowBoundary_whenBudgetExpires() {
        // given
        when(clock.instant()).thenReturn(Instant.EPOCH);
        limits.mail("signup", "mail@example.test", "example-ip");

        // when, then
        when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(59));
        assertLimited(() -> limits.mail("signup", "mail@example.test", "example-ip"));
        when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(60));
        limits.mail("signup", "mail@example.test", "example-ip");
        when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(3599));
        assertLimited(() -> limits.mail("signup", "mail@example.test", "example-ip"));
        when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(3600));
        limits.mail("signup", "mail@example.test", "example-ip");
    }

    @Test
    @DisplayName("동일 시각의 인증 시도가 겹쳐도 성공한 예약 한 건만 반환한다")
    void login_releasesOneReservation_whenAttemptsShareTimestamp() {
        // given
        when(clock.instant()).thenReturn(Instant.EPOCH);
        Runnable successful = limits.login("mail@example.test", "example-ip");
        limits.login("mail@example.test", "example-ip");
        assertLimited(() -> limits.login("mail@example.test", "example-ip"));

        // when
        successful.run();
        limits.login("mail@example.test", "example-ip");

        // then
        assertLimited(() -> limits.login("mail@example.test", "example-ip"));
        when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(900));
        limits.login("mail@example.test", "example-ip");
    }

    @Test
    @DisplayName("현재 비밀번호 확인이 동시에 시작돼도 실패 예산을 초과하지 않는다")
    void reauth_rejectsExcessReservations_whenAttemptsStartTogether() throws Exception {
        // given
        when(clock.instant()).thenReturn(Instant.EPOCH);
        var executor = Executors.newFixedThreadPool(6);
        var start = new CountDownLatch(1);

        try {
            // when
            var results = IntStream.range(0, 6).mapToObj(index -> executor.submit(() -> {
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                try {
                    limits.reauth(1L);
                    return true;
                } catch (BusinessException failure) {
                    assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.AUTH_RATE_LIMIT);
                    return false;
                }
            })).toList();
            start.countDown();
            int accepted = 0;
            for (var result : results) {
                if (result.get(5, TimeUnit.SECONDS)) {
                    accepted++;
                }
            }

            // then
            assertThat(accepted).isEqualTo(2);
            assertLimited(() -> limits.reauth(1L));
            when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(900));
            limits.reauth(1L);
        } finally {
            executor.shutdownNow();
        }
    }

    private void assertLimited(Runnable attempt) {
        assertThatThrownBy(attempt::run).isInstanceOfSatisfying(BusinessException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.AUTH_RATE_LIMIT));
    }
}
