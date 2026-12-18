package com.trade101.domain.stock.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.DisplayName;

class StockSearchServiceTest {

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\t"})
    @DisplayName("검색어가 비었거나 공백뿐이면 목록 준비 여부와 관계없이 INVALID_INPUT을 던진다")
    void search_throwsInvalidInput_blankQuery(String query) {
        // given
        StockSearchService service = new StockSearchService();

        // when & then
        assertThatThrownBy(() -> service.search(query))
                .isInstanceOfSatisfying(BusinessException.class, failure ->
                        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
    }
}
