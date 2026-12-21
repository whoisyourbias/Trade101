package com.trade101.domain.tutor.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ExactAmountTest {
    @Test
    @DisplayName("나누어 떨어지지 않는 원가도 합산한 뒤에만 원 단위로 반올림한다")
    void add_preservesFractions_repeatingDecimal() {
        // given
        ExactAmount third = ExactAmount.of(10).divide(3);

        // when
        ExactAmount sum = third.add(third).add(third);

        // then
        assertThat(sum).isEqualTo(ExactAmount.of(10));
        assertThat(third.subtract(third)).isEqualTo(ExactAmount.ZERO);
        assertThat(ExactAmount.of(5).divide(2).won()).isEqualTo(BigInteger.valueOf(3));
        assertThat(ExactAmount.of(-5).divide(2).won()).isEqualTo(BigInteger.valueOf(-3));
        assertThat(ExactAmount.of(-1).percentOf(ExactAmount.of(32))).isEqualByComparingTo("-3.13");
        assertThat(third.percentOf(ExactAmount.ZERO)).isZero();
    }

    @Test
    @DisplayName("주가 상승으로 평가액이 long 범위를 넘어도 원 단위가 유지된다")
    void multiply_preservesInteger_largePrice() {
        // given
        ExactAmount price = ExactAmount.of(Long.MAX_VALUE);

        // when
        ExactAmount amount = price.multiply(2);

        // then
        assertThat(amount.won()).isEqualTo(new BigInteger("18446744073709551614"));
    }
}
