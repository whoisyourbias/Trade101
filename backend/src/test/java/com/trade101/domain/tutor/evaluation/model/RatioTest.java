package com.trade101.domain.tutor.evaluation.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RatioTest {
    @ParameterizedTest
    @CsvSource({"1,3,33", "2,3,67", "1,2,50", "199,200,100", "0,1,0", "1,8,13",
            "2147483647,2147483647,100", "1,2147483647,0"})
    @DisplayName("정확한 정수 연산으로 반올림하고 원래 분자와 분모를 보존한다")
    void of_roundsPercent_nonzeroDenominator(int numerator, int denominator, int expectedPercent) {
        // given
        // when
        Ratio ratio = Ratio.of(numerator, denominator);

        // then
        assertThat(ratio.numerator()).isEqualTo(numerator);
        assertThat(ratio.denominator()).isEqualTo(denominator);
        assertThat(ratio.percent()).isEqualTo(expectedPercent);
    }

    @Test
    @DisplayName("분모가 0이면 평가 전 또는 평가 대상 없음을 나타내는 null을 반환한다")
    void of_returnsNull_zeroDenominator() {
        // given
        // when
        Ratio ratio = Ratio.of(0, 0);

        // then
        assertThat(ratio).isNull();
    }

    @ParameterizedTest
    @CsvSource({"-1,2", "3,2", "1,-1"})
    @DisplayName("분자와 분모가 유효한 개수 범위를 벗어나면 거절한다")
    void of_rejectsInvalidCounts_outOfRange(int numerator, int denominator) {
        // given
        // when
        // then
        assertThatThrownBy(() -> Ratio.of(numerator, denominator)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("직접 생성할 때도 분모 0과 일치하지 않는 퍼센트를 거절한다")
    void constructor_rejectsInconsistentRatio_invalidComponents() {
        // given
        // when
        // then
        assertThatThrownBy(() -> new Ratio(0, 0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Ratio(1, 3, 34)).isInstanceOf(IllegalArgumentException.class);
    }
}
