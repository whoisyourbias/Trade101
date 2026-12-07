package com.trade101.domain.stock.gateway;

import com.trade101.global.time.CollectionDeadline;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface PopularStockGateway {
    RankingPage getRanking(Optional<String> nextKey, CollectionDeadline deadline);

    Map<String, Quote> getQuotes(List<String> stockCodes, CollectionDeadline deadline);

    final class RankingReadTimeout extends BusinessException {
        public RankingReadTimeout() {
            super(ErrorCode.KIWOOM_UPSTREAM_ERROR);
        }
    }

    record Ranking(String stockCode, String stockName, int rank, BigDecimal referencePrice,
                   BigDecimal baseChangeRatePercent, BigDecimal previousBaseChangeRatePercent,
                   LocalDateTime referenceAt) {}

    record RankingPage(List<Ranking> items, Optional<String> nextKey) {}

    record Quote(BigDecimal currentPrice, BigDecimal changeAmount, BigDecimal changeRatePercent) {}
}
