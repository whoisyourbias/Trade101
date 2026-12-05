package com.trade101.domain.order.gateway;

import com.trade101.global.realtime.RealtimeEvent;
import com.trade101.global.realtime.TradeSide;
import java.math.BigDecimal;
import java.time.LocalTime;

public record OrderUpdateReceived(
        String orderNumber, String originalOrderNumber, String stockCode,
        Status status, TradeSide side, Action action,
        Long orderQuantity, BigDecimal orderPrice, Long remainingQuantity,
        Long cumulativeFilledQuantity, BigDecimal averageFilledPrice,
        String executionNumber, BigDecimal executionPrice, Long executionQuantity,
        LocalTime orderEventTime) implements RealtimeEvent.Data {

    @Override
    public RealtimeEvent.Type eventType() {
        return RealtimeEvent.Type.ORDER_UPDATE;
    }

    // 체결 통지 자체는 주문 전체의 체결 완료를 보장하지 않는다.
    public enum Status { RECEIVED, CONFIRMED, EXECUTED, CANCELLED, REJECTED, UNKNOWN }

    public enum Action { NEW, MODIFY, CANCEL, UNKNOWN }
}
