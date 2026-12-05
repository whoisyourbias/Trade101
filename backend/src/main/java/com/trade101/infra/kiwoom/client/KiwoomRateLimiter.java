package com.trade101.infra.kiwoom.client;

import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.springframework.stereotype.Component;

@Component
public final class KiwoomRateLimiter {
    private record Key(String appKey, String apiId) {}
    public interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    private static final long WINDOW = TimeUnit.SECONDS.toNanos(1);
    private static final Map<String, Integer> TR_LIMITS = Map.of("au10001", 5, "au10002", 5, "ka10001", 5);
    // Domestic mock-trading cap for business TRs in this client (#39).
    private static final Map<String, Integer> MOCK_BUSINESS_CAPS = Map.of("ka10001", 1);

    private final Map<Key, ArrayDeque<Long>> windows = new ConcurrentHashMap<>();
    private final LongSupplier clock;
    private final Sleeper sleeper;

    public KiwoomRateLimiter() {
        this(System::nanoTime, duration -> TimeUnit.NANOSECONDS.sleep(duration.toNanos()));
    }

    public KiwoomRateLimiter(LongSupplier clock, Sleeper sleeper) {
        this.clock = clock;
        this.sleeper = sleeper;
    }

    public void acquire(String appKey, String apiId, Duration maxWait) {
        Integer trLimit = TR_LIMITS.get(apiId);
        if (trLimit == null || maxWait.isNegative()) {
            throw new IllegalArgumentException("Unsupported rate limit policy");
        }
        int limit = Math.min(trLimit, MOCK_BUSINESS_CAPS.getOrDefault(apiId, trLimit));
        long started = clock.getAsLong();
        long budget = maxWait.toNanos();
        var slots = windows.computeIfAbsent(new Key(appKey, apiId), ignored -> new ArrayDeque<>());
        while (true) {
            long delay;
            synchronized (slots) {
                long now = clock.getAsLong();
                long remaining = budget - (now - started);
                if (remaining < 0) {
                    throw new BusinessException(ErrorCode.KIWOOM_RATE_LIMIT);
                }
                while (!slots.isEmpty() && now - slots.getFirst() >= WINDOW) {
                    slots.removeFirst();
                }
                if (slots.size() < limit) {
                    slots.addLast(now);
                    return;
                }
                delay = WINDOW - (now - slots.getFirst());
                if (delay > remaining) {
                    throw new BusinessException(ErrorCode.KIWOOM_RATE_LIMIT);
                }
            }
            try {
                sleeper.sleep(Duration.ofNanos(delay));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new BusinessException(ErrorCode.KIWOOM_UPSTREAM_ERROR);
            }
        }
    }
}
