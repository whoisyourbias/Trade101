package com.trade101.infra.kiwoom.client;

import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.time.CollectionDeadline;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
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

    private static final long WINDOW = TimeUnit.SECONDS.toNanos(1);
    private static final Map<String, Integer> TR_LIMITS = Map.of("au10001", 5, "au10002", 5, "ka10001", 5, "ka00198", 5, "ka10095", 5, "ka10099", 5, "kt00001", 1, "kt00018", 1, "ka10075", 5, "ka10076", 5);
    // Domestic mock-trading cap for business TRs in this client (#39).
    private static final Map<String, Integer> MOCK_BUSINESS_CAPS = Map.of("ka10001", 1, "ka00198", 1, "ka10095", 1, "ka10099", 1, "kt00001", 1, "kt00018", 1, "ka10075", 1, "ka10076", 1);

    private final Map<Key, Window> windows = new ConcurrentHashMap<>();
    private final LongSupplier clock;
    private final Sleeper sleeper;
    private final Supplier<ReentrantLock> dispatchLocks;

    public KiwoomRateLimiter() {
        this(System::nanoTime, duration -> TimeUnit.NANOSECONDS.sleep(duration.toNanos()));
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
                sleeper.sleep(Duration.ofNanos(delay));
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
