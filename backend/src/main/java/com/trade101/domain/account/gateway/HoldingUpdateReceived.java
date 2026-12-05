package com.trade101.domain.account.gateway;

import com.trade101.global.realtime.RealtimeEvent;
import java.math.BigDecimal;

public record HoldingUpdateReceived(
        String stockCode, BigDecimal currentPrice, Long holdingQuantity,
        Long availableOrderQuantity, BigDecimal purchaseUnitPrice,
        BigDecimal totalPurchaseAmount) implements RealtimeEvent.Data {

    @Override
    public RealtimeEvent.Type eventType() {
        return RealtimeEvent.Type.HOLDING_UPDATE;
    }
}
