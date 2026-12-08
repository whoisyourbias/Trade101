package com.trade101.domain.stock.gateway;

import com.trade101.global.event.RealtimeEvent;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

public interface MemberRealtimeGateway {
    interface Subscription extends AutoCloseable {
        @Override
        void close();
    }

    Subscription open(long memberId, long connectionVersion, List<String> symbols, BooleanSupplier allowed,
            Consumer<RealtimeEvent> events, Consumer<Throwable> ended);
}
