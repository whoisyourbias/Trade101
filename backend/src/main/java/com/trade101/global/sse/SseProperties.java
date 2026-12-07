package com.trade101.global.sse;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("trade101.sse")
public record SseProperties(
        @DefaultValue("15s") Duration heartbeatInterval,
        @DefaultValue("5s") Duration writeTimeout,
        @DefaultValue("64") int maxPendingFrames,
        @DefaultValue("16384") int maxFrameBytes) {

    private static final int MIN_FRAME_BYTES = 13;

    public SseProperties {
        if (heartbeatInterval.isNegative() || heartbeatInterval.isZero()
                || writeTimeout.isNegative() || writeTimeout.isZero()
                || maxPendingFrames < 1 || maxFrameBytes < MIN_FRAME_BYTES) {
            throw new IllegalArgumentException("Invalid SSE limits");
        }
    }
}
