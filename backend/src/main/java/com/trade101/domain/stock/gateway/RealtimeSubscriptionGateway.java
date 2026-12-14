package com.trade101.domain.stock.gateway;

import com.trade101.global.sse.SseMemberIdentity;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;

public interface RealtimeSubscriptionGateway {
    default CompletionStage<Void> change(SseMemberIdentity.Owner owner, String stockCode, boolean subscribed) {
        return change(owner, stockCode, subscribed, new RequestLifetime());
    }

    CompletionStage<Void> change(SseMemberIdentity.Owner owner, String stockCode, boolean subscribed,
            RequestLifetime lifetime);

    default CompletionStage<Void> changeDetail(SseMemberIdentity.Owner owner, String stockCode, boolean subscribed) {
        return change(owner, stockCode, subscribed);
    }

    final class RequestLifetime {
        private enum State { WAITING, STARTED, EXPIRED }

        private final AtomicReference<State> state = new AtomicReference<>(State.WAITING);

        public boolean tryStart() {
            return state.compareAndSet(State.WAITING, State.STARTED);
        }

        public void expire() {
            state.compareAndSet(State.WAITING, State.EXPIRED);
        }

        public boolean isExpired() {
            return state.get() == State.EXPIRED;
        }
    }
}
