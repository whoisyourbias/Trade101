package com.trade101.domain.order.dto;

import com.trade101.domain.order.gateway.OrderSide;
import com.trade101.domain.order.gateway.OrderQueryGateway.UnfilledOrder;
import java.math.BigDecimal;
import java.util.List;

public record UnfilledOrdersResponse(List<Item> items, boolean hasMore, String nextCursor) {
    public UnfilledOrdersResponse {
        items = List.copyOf(items);
    }

    public record Item(String orderNumber, String originalOrderNumber, String stockCode, String stockName,
            OrderSide side, String orderCategory, String orderTypeLabel, String orderStatusLabel,
            Long orderQuantity, BigDecimal orderPrice, Long remainingQuantity,
            BigDecimal cumulativeFilledAmount, String orderedTime) {
        public static Item from(UnfilledOrder value) {
            return new Item(value.orderNumber(), value.originalOrderNumber(), value.stockCode(), value.stockName(),
                    value.side(), value.orderCategory(), value.orderTypeLabel(), value.orderStatusLabel(),
                    value.orderQuantity(), value.orderPrice(), value.remainingQuantity(), value.cumulativeFilledAmount(),
                    value.orderedTime());
        }
    }
}
