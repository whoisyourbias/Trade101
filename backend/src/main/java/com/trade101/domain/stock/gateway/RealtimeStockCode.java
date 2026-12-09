package com.trade101.domain.stock.gateway;

import com.trade101.domain.stock.gateway.StockTradeReceived.Exchange;
import java.util.regex.Pattern;

public final class RealtimeStockCode {
    private static final Pattern FORMAT = Pattern.compile("[0-9A-Z]{6}(?:_NX|_AL)?");

    private RealtimeStockCode() {}

    public static boolean valid(String code) {
        return code != null && FORMAT.matcher(code).matches();
    }

    public static String forTrade(StockTradeReceived trade) {
        return switch (trade.exchange()) {
            case KRX -> trade.stockCode();
            case NXT -> trade.stockCode() + "_NX";
            case SOR -> trade.stockCode() + "_AL";
            case UNKNOWN -> null;
        };
    }
}
