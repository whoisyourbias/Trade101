package com.trade101.domain.tutor.sandbox;

import com.trade101.domain.tutor.sandbox.PortfolioValuation.HoldingValuation;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.function.BiFunction;
import java.util.function.Function;

public enum BalanceField {
    QUANTITY("quantity", "주", (value, item) -> BigDecimal.valueOf(item.holding().quantity())),
    RESERVED_QUANTITY("reservedQuantity", "주", (value, item) -> BigDecimal.valueOf(item.holding().reservedQuantity())),
    AVAILABLE_QUANTITY("availableQuantity", "주", (value, item) ->
            BigDecimal.valueOf(item.holding().quantity() - item.holding().reservedQuantity())),
    CASH("cash", "원", value -> BigDecimal.valueOf(value.portfolio().cash())),
    RESERVED_CASH("reservedCash", "원", value -> BigDecimal.valueOf(value.portfolio().reservedCash())),
    AVAILABLE_CASH("availableCash", "원", value ->
            BigDecimal.valueOf(value.portfolio().cash() - value.portfolio().reservedCash())),
    PURCHASE_AMOUNT("purchaseAmount", "원", (value, item) -> won(item.holding().purchaseAmount())),
    AVERAGE_PRICE("averagePrice", "원", (value, item) -> won(item.holding().averagePrice())),
    MARKET_VALUE("marketValue", "원", (value, item) -> won(item.marketValue())),
    UNREALIZED_PNL("unrealizedPnl", "원", (value, item) -> won(item.unrealizedPnl())),
    RETURN_RATE("returnRate", "%", (value, item) -> item.returnRate()),
    WEIGHT("weight", "%", (value, item) -> item.weight(value.totalMarketValue())),
    TOTAL_PURCHASE_AMOUNT("totalPurchaseAmount", "원", value -> won(value.totalPurchaseAmount())),
    TOTAL_MARKET_VALUE("totalMarketValue", "원", value -> won(value.totalMarketValue())),
    TOTAL_UNREALIZED_PNL("totalUnrealizedPnl", "원", value -> won(value.totalUnrealizedPnl())),
    TOTAL_RETURN_RATE("totalReturnRate", "%", PortfolioValuation::totalReturnRate),
    REALIZED_PNL("realizedPnl", "원", value -> won(value.realizedPnl())),
    TOTAL_ASSETS("totalAssets", "원", value -> won(value.totalAssets()));

    private final String field;
    private final String unit;
    private final BiFunction<PortfolioValuation, String, BigDecimal> read;

    BalanceField(String field, String unit, Function<PortfolioValuation, BigDecimal> account) {
        this.field = field;
        this.unit = unit;
        this.read = (value, symbol) -> account.apply(value);
    }

    BalanceField(String field, String unit, BiFunction<PortfolioValuation, HoldingValuation, BigDecimal> position) {
        this.field = field;
        this.unit = unit;
        this.read = (value, symbol) -> value.holdings().stream()
                .filter(item -> item.holding().symbol().equals(symbol))
                .findFirst().map(item -> position.apply(value, item)).orElse(BigDecimal.ZERO);
    }

    public static BalanceField resolve(String name) {
        return Arrays.stream(values()).filter(candidate -> candidate.field.equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("지원하지 않는 잔고 항목"));
    }

    public String unit() {
        return unit;
    }

    BigDecimal value(PortfolioValuation valuation, String symbol) {
        return read.apply(valuation, symbol);
    }

    private static BigDecimal won(ExactAmount amount) {
        return new BigDecimal(amount.won());
    }
}
