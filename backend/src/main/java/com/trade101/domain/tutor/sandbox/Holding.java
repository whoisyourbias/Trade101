package com.trade101.domain.tutor.sandbox;

public record Holding(String symbol, int quantity, int reservedQuantity, ExactAmount purchaseAmount) {
    static Holding empty(String symbol) {
        return new Holding(symbol, 0, 0, ExactAmount.ZERO);
    }

    public ExactAmount averagePrice() {
        return quantity == 0 ? ExactAmount.ZERO : purchaseAmount.divide(quantity);
    }

    Holding withReservation(int reserved) {
        return new Holding(symbol, quantity, reserved, purchaseAmount);
    }
}
