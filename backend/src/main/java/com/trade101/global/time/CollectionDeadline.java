package com.trade101.global.time;

import java.time.Duration;
import java.util.function.LongSupplier;

public final class CollectionDeadline {
    private final long expiresAt;
    private final LongSupplier clock;

    private CollectionDeadline(Duration budget, LongSupplier clock) {
        this.expiresAt = clock.getAsLong() + budget.toNanos();
        this.clock = clock;
    }

    public static CollectionDeadline after(Duration budget, LongSupplier clock) {
        return new CollectionDeadline(budget, clock);
    }

    public long remainingNanos() {
        return Math.max(0, expiresAt - clock.getAsLong());
    }

    public boolean expired() {
        return remainingNanos() == 0;
    }
}
