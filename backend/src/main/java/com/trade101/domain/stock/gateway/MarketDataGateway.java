package com.trade101.domain.stock.gateway;

import java.math.BigDecimal;

public interface MarketDataGateway {

    StockBasicInfo getStockBasicInfo(Long memberId, String stockCode);

    default StockBasicInfo getStockDetailQuote(Long memberId, String stockCode) {
        return getStockBasicInfo(memberId, stockCode);
    }

    record StockBasicInfo(String stockCode, BigDecimal currentPrice, Direction direction, String stockName,
                          BigDecimal changeAmount, BigDecimal changeRatePercent) {
        public StockBasicInfo(String stockCode, BigDecimal currentPrice, Direction direction) {
            this(stockCode, currentPrice, direction, null, null, null);
        }
    }

    enum Direction {
        UP,
        DOWN,
        UNSPECIFIED
    }
}
