package com.trade101.domain.stock.gateway;

import java.math.BigDecimal;

public interface MarketDataGateway {

    StockBasicInfo getStockBasicInfo(Long memberId, String stockCode);

    record StockBasicInfo(String stockCode, BigDecimal currentPrice, Direction direction) {}

    enum Direction {
        UP,
        DOWN,
        UNSPECIFIED
    }
}
