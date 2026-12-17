package com.trade101.infra.kiwoom.client;

import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.time.CollectionDeadline;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public final class KiwoomRateLimiter {
    private record Key(String appKey, String apiId) {}
    public interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;

        default void sleep(Duration duration, CountDownLatch invalidated) throws InterruptedException {
            sleep(duration);
        }
    }

    public record CancellableCheck(Runnable check, CountDownLatch invalidated) implements Runnable {
        @Override
        public void run() {
            if (invalidated != null && invalidated.getCount() == 0) {
                throw new java.util.concurrent.CancellationException();
            }
            check.run();
        }
    }

    private static final class Window {
        private final ReentrantLock dispatch;
        private final ArrayDeque<Long> completed = new ArrayDeque<>();
        // 키별 맵 연산 안에서만 사용한다. 잠금 대기와 한도 대기 중인 요청도 포함한다.
        private int users;

        private Window(ReentrantLock dispatch) {
            this.dispatch = dispatch;
        }
    }

    private static final Sleeper SYSTEM_SLEEP = new Sleeper() {
        @Override
        public void sleep(Duration duration) throws InterruptedException {
            TimeUnit.NANOSECONDS.sleep(duration.toNanos());
        }

        @Override
        public void sleep(Duration duration, CountDownLatch invalidated) throws InterruptedException {
            if (invalidated == null) {
                sleep(duration);
            } else if (invalidated.await(duration.toNanos(), TimeUnit.NANOSECONDS)) {
                throw new java.util.concurrent.CancellationException();
            }
        }
    };
    private static final long WINDOW = TimeUnit.SECONDS.toNanos(1);
    private static final Map<String, Integer> TR_LIMITS = Map.ofEntries(
            Map.entry("au10001", 5), Map.entry("au10002", 5), Map.entry("ka10001", 5),
            Map.entry("ka00198", 5), Map.entry("ka10095", 5), Map.entry("ka10099", 5),
            Map.entry("kt00001", 1), Map.entry("kt00018", 1),
            Map.entry("kt10000", 5), Map.entry("kt10001", 5), Map.entry("kt10002", 5), Map.entry("kt10003", 5),
            Map.entry("ka10075", 5), Map.entry("ka10076", 5),
            Map.entry("ka11079", 5), Map.entry("ka11080", 5),
            Map.entry("ka11081", 5), Map.entry("ka11082", 5), Map.entry("ka11083", 5));
    // 모의투자 업무 TR에는 원본과 별개로 #39 운영 상한을 적용한다.
    private static final Map<String, Integer> MOCK_BUSINESS_CAPS = Map.ofEntries(
            Map.entry("ka10001", 1), Map.entry("ka00198", 1), Map.entry("ka10095", 1), Map.entry("ka10099", 1),
            Map.entry("kt00001", 1), Map.entry("kt00018", 1),
            Map.entry("kt10000", 1), Map.entry("kt10001", 1), Map.entry("kt10002", 1), Map.entry("kt10003", 1),
            Map.entry("ka10075", 1), Map.entry("ka10076", 1),
            Map.entry("ka11079", 1), Map.entry("ka11080", 1),
            Map.entry("ka11081", 1), Map.entry("ka11082", 1), Map.entry("ka11083", 1));

    private final Map<Key, Window> windows = new ConcurrentHashMap<>();
    private final LongSupplier clock;
    private final Sleeper sleeper;
    private final Supplier<ReentrantLock> dispatchLocks;

    public KiwoomRateLimiter() {
        this(System::nanoTime, SYSTEM_SLEEP);
    }

    public KiwoomRateLimiter(LongSupplier clock, Sleeper sleeper) {
        this(clock, sleeper, ReentrantLock::new);
    }

    KiwoomRateLimiter(LongSupplier clock, Sleeper sleeper, Supplier<ReentrantLock> dispatchLocks) {
        this.clock = clock;
        this.sleeper = sleeper;
        this.dispatchLocks = dispatchLocks;
    }

    public <T> T dispatch(String appKey, String apiId, Duration maxWait, Supplier<T> sendUntilResponse) {
        return dispatch(appKey, apiId, maxWait, null, sendUntilResponse);
    }

    <T> T dispatch(String appKey, String apiId, Duration maxWait, CollectionDeadline deadline,
                   Supplier<T> sendUntilResponse) {
        return dispatch(appKey, apiId, maxWait, deadline, () -> {}, sendUntilResponse);
    }

    <T> T dispatch(String appKey, String apiId, Duration maxWait, CollectionDeadline deadline,
                   Runnable beforeSend, Supplier<T> sendUntilResponse) {
        var invalidated = beforeSend instanceof CancellableCheck check ? check.invalidated() : null;
        Integer trLimit = TR_LIMITS.get(apiId);
        if (trLimit == null || maxWait.isNegative()) {
            throw new IllegalArgumentException("Unsupported rate limit policy");
        }
        int limit = Math.min(trLimit, MOCK_BUSINESS_CAPS.getOrDefault(apiId, trLimit));
        long started = clock.getAsLong();
        long budget = maxWait.toNanos();
        var key = new Key(appKey, apiId);
        var window = windows.compute(key, (ignored, existing) -> {
            var active = existing == null ? new Window(dispatchLocks.get()) : existing;
            active.users++;
            return active;
        });
        try {
            while (true) {
                long remaining = waitRemaining(budget, clock.getAsLong() - started, deadline);
                if (remaining < 0 || !window.dispatch.tryLock(remaining, TimeUnit.NANOSECONDS)) {
                    throw new BusinessException(ErrorCode.KIWOOM_RATE_LIMIT);
                }
                long delay;
                try {
                    long now = clock.getAsLong();
                    remaining = waitRemaining(budget, now - started, deadline);
                    if (remaining < 0) {
                        throw new BusinessException(ErrorCode.KIWOOM_RATE_LIMIT);
                    }
                    var completed = window.completed;
                    while (!completed.isEmpty() && now - completed.getFirst() >= WINDOW) {
                        completed.removeFirst();
                    }
                    if (completed.size() < limit) {
                        if (deadline != null && deadline.expired()) {
                            throw new BusinessException(ErrorCode.KIWOOM_UPSTREAM_ERROR);
                        }
                        // 대기 중 선택이 사라진 요청은 전송 시도 전에 중단한다.
                        beforeSend.run();
                        if (deadline != null && deadline.expired()) {
                            throw new BusinessException(ErrorCode.KIWOOM_UPSTREAM_ERROR);
                        }
                        try {
                            return sendUntilResponse.get();
                        } finally {
                            // Release only after the transport attempt and account for uncertain failures too.
                            completed.addLast(clock.getAsLong());
                        }
                    }
                    delay = WINDOW - (now - completed.getFirst());
                    if (delay > remaining) {
                        throw new BusinessException(ErrorCode.KIWOOM_RATE_LIMIT);
                    }
                } finally {
                    window.dispatch.unlock();
                }
                // 선택을 잃은 요청이 다음 전송 시각까지 차트 작업자를 점유하지 않도록 한다.
                sleeper.sleep(Duration.ofNanos(delay), invalidated);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.KIWOOM_UPSTREAM_ERROR);
        } finally {
            windows.computeIfPresent(key, (ignored, active) -> {
                active.users--;
                return active;
            });
        }
    }

    @Scheduled(fixedDelay = 1_000)
    void evictIdleWindows() {
        long now = clock.getAsLong();
        windows.keySet().forEach(key -> windows.computeIfPresent(key, (ignored, active) -> {
            if (active.users != 0) {
                return active;
            }
            Long lastCompleted = active.completed.peekLast();
            return lastCompleted == null || now - lastCompleted >= WINDOW ? null : active;
        }));
    }

    private static long waitRemaining(long budget, long elapsed, CollectionDeadline deadline) {
        long remaining = budget - elapsed;
        if (deadline == null) {
            return remaining;
        }
        return Math.min(remaining, deadline.remainingNanos());
    }
}
