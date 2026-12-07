package com.trade101.domain.stock.gateway;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface PopularStockGateway {
    RankingPage getRanking(Optional<String> nextKey);

    record Ranking(String stockCode, String stockName, int rank, BigDecimal referencePrice,
                   BigDecimal baseChangeRatePercent, BigDecimal previousBaseChangeRatePercent,
                   LocalDateTime referenceAt) {}

    record RankingPage(List<Ranking> items, Optional<String> nextKey) {}
}
