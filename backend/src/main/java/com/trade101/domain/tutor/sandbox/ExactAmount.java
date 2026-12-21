package com.trade101.domain.tutor.sandbox;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;

// 반복 매도에서 원 미만의 원가가 사라지지 않도록 표시할 때까지 기약분수로 유지한다.
public record ExactAmount(BigInteger numerator, BigInteger denominator) {
    static final ExactAmount ZERO = of(0);

    public ExactAmount {
        if (denominator.signum() <= 0) {
            throw new IllegalArgumentException("분모는 양수여야 합니다.");
        }
        BigInteger divisor = numerator.gcd(denominator);
        numerator = numerator.divide(divisor);
        denominator = denominator.divide(divisor);
    }

    static ExactAmount of(long amount) {
        return new ExactAmount(BigInteger.valueOf(amount), BigInteger.ONE);
    }

    ExactAmount add(ExactAmount other) {
        return new ExactAmount(numerator.multiply(other.denominator).add(other.numerator.multiply(denominator)),
                denominator.multiply(other.denominator));
    }

    ExactAmount subtract(ExactAmount other) {
        return add(other.multiply(-1));
    }

    ExactAmount multiply(long factor) {
        return new ExactAmount(numerator.multiply(BigInteger.valueOf(factor)), denominator);
    }

    ExactAmount divide(int quantity) {
        return new ExactAmount(numerator, denominator.multiply(BigInteger.valueOf(quantity)));
    }

    public BigInteger won() {
        return new BigDecimal(numerator).divide(new BigDecimal(denominator), 0, RoundingMode.HALF_UP).toBigIntegerExact();
    }

    BigDecimal percentOf(ExactAmount base) {
        if (base.numerator.signum() == 0) {
            return BigDecimal.ZERO;
        }
        return new BigDecimal(numerator.multiply(base.denominator)).movePointRight(2)
                .divide(new BigDecimal(denominator.multiply(base.numerator)), 2, RoundingMode.HALF_UP);
    }
}
