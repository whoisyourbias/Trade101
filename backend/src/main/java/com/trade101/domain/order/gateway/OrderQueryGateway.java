package com.trade101.domain.order.gateway;

import java.math.BigDecimal;
import java.util.List;

public interface OrderQueryGateway {
    UnfilledPage getUnfilled(Long memberId, OrderQueryCondition condition);
    ExecutionPage getExecutions(Long memberId, OrderQueryCondition condition);

    record UnfilledPage(List<UnfilledOrder> items, String nextCursor) {
        public UnfilledPage {
            items = List.copyOf(items);
        }
    }

    record ExecutionPage(List<OrderExecution> items, String nextCursor) {
        public ExecutionPage {
            items = List.copyOf(items);
        }
    }

    record UnfilledOrder(String orderNumber, String originalOrderNumber, String stockCode, String stockName,
            OrderSide side, String orderCategory, String orderTypeLabel, String orderStatusLabel,
            Long orderQuantity, BigDecimal orderPrice, Long remainingQuantity,
            BigDecimal cumulativeFilledAmount, String orderedTime) {}

    record OrderExecution(String orderNumber, String originalOrderNumber, String stockCode, String stockName,
            OrderSide side, String orderCategory, String orderTypeLabel, String orderStatusLabel,
            Long orderQuantity, BigDecimal orderPrice, Long remainingQuantity,
            BigDecimal filledPrice, Long filledQuantity, String orderedTime) {}
}
