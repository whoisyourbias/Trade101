package com.trade101.infra.kiwoom.adapter;

import com.trade101.domain.stock.gateway.MarketDataGateway;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.api.stock.KiwoomStockApi;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.math.BigDecimal;
import org.springframework.stereotype.Component;

@Component
public final class KiwoomMarketDataAdapter implements MarketDataGateway {

    private final KiwoomCredentialProvider credentials;
    private final KiwoomAuthApi auth;
    private final KiwoomStockApi stockApi;

    public KiwoomMarketDataAdapter(KiwoomCredentialProvider credentials, KiwoomAuthApi auth, KiwoomStockApi stockApi) {
        this.credentials = credentials;
        this.auth = auth;
        this.stockApi = stockApi;
    }

    @Override
    public StockBasicInfo getStockBasicInfo(Long memberId, String stockCode) {
        KiwoomCredential credential;
        try {
            credential = credentials.getMemberCredential(memberId);
        } catch (KiwoomCredentialNotFoundException ex) {
            throw new BusinessException(ErrorCode.KIWOOM_CREDENTIAL_INVALID);
        }

        var token = auth.issue(credential);
        String rawPrice = stockApi.getStockBasicInfo(credential, token, stockCode).currentPrice();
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
            return new StockBasicInfo(stockCode, price, direction);
        } catch (NumberFormatException ex) {
            throw KiwoomException.upstream();
        }
    }
}
