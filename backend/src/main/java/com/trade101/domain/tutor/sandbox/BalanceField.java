package com.trade101.domain.tutor.sandbox;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.function.ToLongBiFunction;

public enum BalanceField {
    QUANTITY("quantity", "주", (portfolio, holding) -> holding.quantity()),
    RESERVED_QUANTITY("reservedQuantity", "주", (portfolio, holding) -> holding.reservedQuantity()),
    AVAILABLE_QUANTITY("availableQuantity", "주", (portfolio, holding) -> holding.quantity() - holding.reservedQuantity()),
    CASH("cash", "원", (portfolio, holding) -> portfolio.cash()),
    RESERVED_CASH("reservedCash", "원", (portfolio, holding) -> portfolio.reservedCash()),
    AVAILABLE_CASH("availableCash", "원", (portfolio, holding) -> portfolio.cash() - portfolio.reservedCash());

    private final String field;
    private final String unit;
    private final ToLongBiFunction<SandboxPortfolio, Holding> read;

    BalanceField(String field, String unit, ToLongBiFunction<SandboxPortfolio, Holding> read) {
        this.field = field;
        this.unit = unit;
        this.read = read;
    }

    public static BalanceField resolve(String name) {
        return Arrays.stream(values()).filter(candidate -> candidate.field.equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("지원하지 않는 잔고 항목"));
    }

    public String unit() {
        return unit;
    }

    BigDecimal value(SandboxPortfolio portfolio, String symbol) {
        Holding holding = portfolio.holdings().stream().filter(item -> item.symbol().equals(symbol))
                .findFirst().orElseGet(() -> Holding.empty(symbol));
        return BigDecimal.valueOf(read.applyAsLong(portfolio, holding));
    }
}
