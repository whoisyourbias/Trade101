package com.trade101.domain.order.entity;

import com.trade101.global.error.ErrorCode;
import java.time.Instant;

public record OrderLog(long id, long memberId, String requestId, String idempotencyKey,
        String requestContent, String orderNumber, Status status, ErrorCode error,
        Instant createdAt, Instant processingStartedAt) {
    public enum Status { PROCESSING, NOT_SENT, ACCEPTED, REJECTED, UNKNOWN }
}
