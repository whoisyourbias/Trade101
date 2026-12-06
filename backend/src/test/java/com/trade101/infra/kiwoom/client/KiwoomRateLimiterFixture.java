package com.trade101.infra.kiwoom.client;

import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

public final class KiwoomRateLimiterFixture {
    private KiwoomRateLimiterFixture() {}

    public static KiwoomRateLimiter withDispatchLocks(LongSupplier clock, KiwoomRateLimiter.Sleeper sleeper,
                                                      Supplier<ReentrantLock> dispatchLocks) {
        return new KiwoomRateLimiter(clock, sleeper, dispatchLocks);
    }
}
