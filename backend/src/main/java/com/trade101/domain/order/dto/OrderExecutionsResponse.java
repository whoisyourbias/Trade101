package com.trade101.domain.order.dto;

import com.trade101.domain.order.gateway.OrderSide;
import com.trade101.domain.order.gateway.OrderQueryGateway.OrderExecution;
import java.math.BigDecimal;
import java.util.List;

public record OrderExecutionsResponse(List<Item> items, boolean hasMore, String nextCursor) {
    public OrderExecutionsResponse {
        items = List.copyOf(items);
    }

    public record Item(String orderNumber, String originalOrderNumber, String stockCode, String stockName,
            OrderSide side, String orderCategory, String orderTypeLabel, String orderStatusLabel,
            Long orderQuantity, BigDecimal orderPrice, Long remainingQuantity,
            BigDecimal filledPrice, Long filledQuantity, String orderedTime) {
        public static Item from(OrderExecution value) {
            return new Item(value.orderNumber(), value.originalOrderNumber(), value.stockCode(), value.stockName(),
                    value.side(), value.orderCategory(), value.orderTypeLabel(), value.orderStatusLabel(),
                    value.orderQuantity(), value.orderPrice(), value.remainingQuantity(), value.filledPrice(),
                    value.filledQuantity(), value.orderedTime());
        }
    }
}
