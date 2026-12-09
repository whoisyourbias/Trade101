package com.trade101.domain.member.service;

import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.springframework.stereotype.Component;

@Component
public class MemberLifecycle {
    private final Object[] locks = IntStream.range(0, 128).mapToObj(i -> new Object()).toArray();

    public <T> T ordered(long memberId, Supplier<T> action) {
        synchronized (locks[Math.floorMod(Long.hashCode(memberId), locks.length)]) {
            return action.get();
        }
    }
}
