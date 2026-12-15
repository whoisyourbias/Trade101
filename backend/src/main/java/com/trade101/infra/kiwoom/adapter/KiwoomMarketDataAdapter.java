package com.trade101.infra.kiwoom.adapter;

import com.trade101.domain.stock.gateway.MarketDataGateway;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.api.stock.KiwoomStockApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.math.BigDecimal;
import org.springframework.stereotype.Component;

@Component
public final class KiwoomMarketDataAdapter implements MarketDataGateway {

    private final KiwoomCredentialProvider credentials;
    private final KiwoomStockApi stockApi;

    public KiwoomMarketDataAdapter(KiwoomCredentialProvider credentials, KiwoomStockApi stockApi) {
        this.credentials = credentials;
        this.stockApi = stockApi;
    }

    @Override
    public StockBasicInfo getStockBasicInfo(Long memberId, String stockCode) {
        return load(memberId, stockCode, false);
    }

    @Override
    public StockBasicInfo getStockDetailQuote(Long memberId, String stockCode) {
        return load(memberId, stockCode, true);
    }

    private StockBasicInfo load(Long memberId, String stockCode, boolean detail) {
        KiwoomCredential credential;
        try {
            credential = credentials.getMemberCredential(memberId);
        } catch (KiwoomCredentialNotFoundException ex) {
            throw new BusinessException(ErrorCode.KIWOOM_CONNECTION_REQUIRED);
        }

        var response = stockApi.getStockBasicInfo(credential, stockCode);
        String rawPrice = response.currentPrice();
        if (detail && (response.stockName() == null || response.stockName().isBlank())
                && (rawPrice == null || rawPrice.isBlank())) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        if (rawPrice == null || rawPrice.isBlank()) {
            throw KiwoomException.upstream();
        }

        try {
            var price = new BigDecimal(rawPrice).abs();
            var direction = switch (rawPrice.charAt(0)) {
                case '+' -> Direction.UP;
                case '-' -> Direction.DOWN;
                default -> Direction.UNSPECIFIED;
            };
            return new StockBasicInfo(stockCode, price, direction, response.stockName(),
                    optionalNumber(response.changeAmount()), optionalNumber(response.changeRatePercent()));
        } catch (NumberFormatException ex) {
            throw KiwoomException.upstream();
        }
    }
    private static BigDecimal optionalNumber(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(raw.strip());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
