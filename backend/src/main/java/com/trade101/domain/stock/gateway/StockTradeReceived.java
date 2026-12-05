package com.trade101.domain.stock.gateway;

import com.trade101.global.realtime.RealtimeEvent;
import com.trade101.global.realtime.TradeSide;
import java.math.BigDecimal;
import java.time.LocalTime;

public record StockTradeReceived(
        String stockCode, Exchange exchange, LocalTime tradeTime,
        BigDecimal currentPrice, PriceMovement priceMovement,
        BigDecimal changeAmount, BigDecimal changeRatePercent,
        Long tradeQuantity, TradeSide tradeSide, Long cumulativeVolume) implements RealtimeEvent.Data {

    @Override
    public RealtimeEvent.Type eventType() {
        return RealtimeEvent.Type.STOCK_TRADE;
    }

    public enum Exchange { KRX, NXT, SOR, UNKNOWN }

    public enum PriceMovement { LIMIT_UP, UP, FLAT, LIMIT_DOWN, DOWN, UNKNOWN }
}
