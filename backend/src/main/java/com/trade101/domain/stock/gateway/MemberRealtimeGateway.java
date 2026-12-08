package com.trade101.domain.stock.gateway;

import com.trade101.global.event.RealtimeEvent;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.function.Consumer;

public interface MemberRealtimeGateway {
    interface Subscription extends AutoCloseable {
        @Override
        void close();
    }

    @FunctionalInterface
    interface FrameDispatch {
        CompletableFuture<?> send(Supplier<CompletableFuture<?>> transmission);
    }

    Subscription open(long memberId, long connectionVersion, List<String> symbols, Runnable requireCurrent,
            FrameDispatch frameDispatch,
            Consumer<RealtimeEvent> events, Consumer<Throwable> ended);
}
