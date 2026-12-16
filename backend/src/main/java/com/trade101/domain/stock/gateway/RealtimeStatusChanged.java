package com.trade101.domain.stock.gateway;

import com.trade101.global.event.RealtimeEvent;
import java.util.Objects;

/** 서버와 키움 사이 실시간 연결 상태. 실패 원인·재시도 횟수는 담지 않는다. */
public record RealtimeStatusChanged(Status status) implements RealtimeEvent.Data {
    public RealtimeStatusChanged {
        Objects.requireNonNull(status);
    }

    @Override
    public RealtimeEvent.Type eventType() {
        return RealtimeEvent.Type.REALTIME_STATUS;
    }

    public enum Status { RECOVERING, READY, UNAVAILABLE }
}
