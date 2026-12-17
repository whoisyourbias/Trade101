package com.trade101.domain.order.gateway;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.trade101.global.error.ErrorCode;

public interface OrderGateway {
    Result placeOrder(Long memberId, Command command);

    record Command(String action, String stockCode, String orderType, long quantity, Long price,
            @JsonInclude(JsonInclude.Include.NON_NULL) String targetOrderNumber) {
        public Command(String action, String stockCode, String orderType, long quantity, Long price) {
            this(action, stockCode, orderType, quantity, price, null);
        }
    }

    sealed interface Result permits Accepted, Rejected, NotSent, Unknown {}
    record Accepted(String orderNumber) implements Result {}
    record Rejected(ErrorCode error) implements Result {}
    record NotSent(ErrorCode error) implements Result {}
    record Unknown() implements Result {}
}
