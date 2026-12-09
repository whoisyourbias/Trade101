package com.trade101.infra.kiwoom.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class KiwoomRateLimiterEvictionTest {
    private static final String APP = "test-candidate";
    private static final String TR = "au10001";
    private static final long SECOND = TimeUnit.SECONDS.toNanos(1);

    @Test
    @DisplayName("실패한 발급도 한도에 포함하고 제한 창이 지나면 버킷을 제거한다")
    void evict_removesIdleWindow_whenFailedAttemptHasExpired() {
        // given
        var clock = new AtomicLong();
        var created = new AtomicInteger();
        var limit = new KiwoomRateLimiter(clock::get, duration -> clock.addAndGet(duration.toNanos()), () -> {
            created.incrementAndGet();
            return new ReentrantLock();
        });
        assertThatThrownBy(() -> limit.dispatch(APP, TR, Duration.ZERO, () -> {
            throw new IllegalStateException("test transport failure");
        })).isInstanceOf(IllegalStateException.class);
        for (int call = 0; call < 4; call++) {
            limit.dispatch(APP, TR, Duration.ZERO, () -> true);
        }

        // when
        clock.set(SECOND - 1);
        limit.evictIdleWindows();
        assertThatThrownBy(() -> limit.dispatch(APP, TR, Duration.ZERO, () -> true))
                .isInstanceOfSatisfying(BusinessException.class,
                        failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_RATE_LIMIT));
        clock.set(SECOND);
        limit.evictIdleWindows();
        limit.dispatch(APP, TR, Duration.ZERO, () -> true);

        // then
        assertThat(created).hasValue(2);
    }

    @Test
    @DisplayName("같은 키와 TR에 처리 중인 호출과 대기 호출이 있으면 버킷을 유지한다")
    void evict_keepsSharedWindow_whenDispatchIsInFlightAndAnotherCallerWaits() throws Exception {
        // given
        var clock = new AtomicLong();
        var sent = new CountDownLatch(1);
        var queued = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var lockAttempts = new AtomicInteger();
        var created = new AtomicInteger();
        var executor = Executors.newFixedThreadPool(2);
        var limit = new KiwoomRateLimiter(clock::get, duration -> clock.addAndGet(duration.toNanos()), () -> {
            created.incrementAndGet();
            return new ReentrantLock() {
                @Override
                public boolean tryLock(long time, TimeUnit unit) throws InterruptedException {
                    if (lockAttempts.incrementAndGet() == 2) {
                        queued.countDown();
                    }
                    return super.tryLock(time, unit);
                }
            };
        });

        try {
            var first = executor.submit(() -> limit.dispatch(APP, TR, Duration.ZERO, () -> {
                sent.countDown();
                try {
                    assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(failure);
                }
                return true;
            }));
            assertThat(sent.await(5, TimeUnit.SECONDS)).isTrue();
            var second = executor.submit(() -> limit.dispatch(APP, TR, Duration.ofSeconds(5), () -> true));
            assertThat(queued.await(5, TimeUnit.SECONDS)).isTrue();

            // when
            clock.set(2 * SECOND);
            limit.evictIdleWindows();

            // then
            assertThatThrownBy(() -> limit.dispatch(APP, TR, Duration.ZERO, () -> true))
                    .isInstanceOfSatisfying(BusinessException.class,
                            failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_RATE_LIMIT));
            release.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS)).isTrue();
            assertThat(second.get(5, TimeUnit.SECONDS)).isTrue();
            assertThat(created).hasValue(1);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }
}
