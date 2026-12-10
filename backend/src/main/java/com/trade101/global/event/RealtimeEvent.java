package com.trade101.global.event;

import java.time.Instant;
import java.util.Objects;

public record RealtimeEvent(Type type, EventAudience audience, Instant receivedAt, Data data) {
    public RealtimeEvent {
        Objects.requireNonNull(type);
        Objects.requireNonNull(audience);
        Objects.requireNonNull(receivedAt);
        Objects.requireNonNull(data);
        if (type != data.eventType()) {
            throw new IllegalArgumentException("Event type does not match data");
        }
        if (type.accountEvent() && audience.scope() != EventAudience.Scope.MEMBER) {
            throw new IllegalArgumentException("Account event requires a member audience");
        }
    }

    public static RealtimeEvent of(EventAudience audience, Instant receivedAt, Data data) {
        return new RealtimeEvent(data.eventType(), audience, receivedAt, data);
    }

    public interface Data {
        Type eventType();
    }

    public enum Type {
        STOCK_TRADE, ORDER_UPDATE, HOLDING_UPDATE, REALTIME_STATUS;

        boolean accountEvent() {
            return this == ORDER_UPDATE || this == HOLDING_UPDATE;
        }
    }
}
