package com.trade101.infra.kiwoom.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;

public final class KiwoomTestTime extends Clock {
    private final Instant start;
    private final ZoneId zone;
    private final AtomicLong elapsed;

    public KiwoomTestTime(Instant start) {
        this(start, ZoneOffset.UTC, new AtomicLong());
    }

    private KiwoomTestTime(Instant start, ZoneId zone, AtomicLong elapsed) {
        this.start = start;
        this.zone = zone;
        this.elapsed = elapsed;
    }

    public long nanoTime() {
        return elapsed.get();
    }

    public void advance(Duration duration) {
        if (duration.isNegative()) {
            throw new IllegalArgumentException("Time cannot move backwards");
        }
        elapsed.addAndGet(duration.toNanos());
    }

    @Override
    public Instant instant() {
        return start.plusNanos(nanoTime());
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return new KiwoomTestTime(start, zone, elapsed);
    }
}
