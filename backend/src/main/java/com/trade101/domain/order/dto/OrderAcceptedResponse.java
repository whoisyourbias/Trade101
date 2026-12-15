package com.trade101.domain.order.dto;

import io.swagger.v3.oas.annotations.media.Schema;

public record OrderAcceptedResponse(@Schema(description = "키움 주문번호. 앞자리 0 유지") String orderNumber,
        @Schema(description = "접수 확인이며 체결 완료가 아님", allowableValues = "ACCEPTED") String status) {}
