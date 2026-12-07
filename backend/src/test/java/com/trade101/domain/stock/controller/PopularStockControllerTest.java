package com.trade101.domain.stock.controller;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.trade101.domain.stock.dto.PopularStockSnapshotResponse;
import com.trade101.domain.stock.dto.PopularStockSnapshotResponse.QuoteStatus;
import com.trade101.domain.stock.dto.PopularStockSnapshotResponse.RankingStatus;
import com.trade101.domain.stock.dto.PopularStockSnapshotResponse.Row;
import com.trade101.domain.stock.service.PopularStockSnapshotService;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(PopularStockController.class)
class PopularStockControllerTest {
    private static final Instant RANKED_AT = Instant.parse("2026-12-06T01:00:00Z");

    @Autowired MockMvc mvc;
    @MockitoBean PopularStockSnapshotService service;

    @Test
    @DisplayName("비로그인 요청에 순위 기준 시점의 시세 정보를 반환한다")
    void getPopularStocks_returnsRankSnapshot_whenAnonymous() throws Exception {
        // given
        var row = new Row("005930", "삼성전자", 1, BigDecimal.valueOf(70000), BigDecimal.ZERO,
                BigDecimal.ZERO, LocalDateTime.parse("2026-12-06T10:00:00"),
                BigDecimal.valueOf(71000), BigDecimal.valueOf(-1000), BigDecimal.valueOf(-1.39),
                RANKED_AT.plusSeconds(1), QuoteStatus.AVAILABLE);
        when(service.getSnapshot()).thenReturn(new PopularStockSnapshotResponse(List.of(row), RANKED_AT, RankingStatus.STALE));

        // when
        var response = mvc.perform(get("/api/stocks/popular"));

        // then
        response.andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.rankedAt").value("2026-12-06T01:00:00Z"))
                .andExpect(jsonPath("$.data.rankingStatus").value("STALE"))
                .andExpect(jsonPath("$.data.items[0].stockCode").value("005930"))
                .andExpect(jsonPath("$.data.items[0].stockName").value("삼성전자"))
                .andExpect(jsonPath("$.data.items[0].rank").value(1))
                .andExpect(jsonPath("$.data.items[0].referencePrice").value(70000))
                .andExpect(jsonPath("$.data.items[0].baseChangeRatePercent").value(0))
                .andExpect(jsonPath("$.data.items[0].previousBaseChangeRatePercent").value(0))
                .andExpect(jsonPath("$.data.items[0].referenceAt").value("2026-12-06T10:00:00"))
                .andExpect(jsonPath("$.data.items[0].currentPrice").value(71000))
                .andExpect(jsonPath("$.data.items[0].changeAmount").value(-1000))
                .andExpect(jsonPath("$.data.items[0].changeRatePercent").value(-1.39))
                .andExpect(jsonPath("$.data.items[0].quoteCheckedAt").value("2026-12-06T01:00:01Z"))
                .andExpect(jsonPath("$.data.items[0].quoteStatus").value("AVAILABLE"))
                .andExpect(jsonPath("$.error").value(nullValue()));
    }

    @Test
    void distinguishesEmptyRankingFromFailure() throws Exception {
        when(service.getSnapshot()).thenReturn(new PopularStockSnapshotResponse(List.of(), RANKED_AT, RankingStatus.FRESH));

        mvc.perform(get("/api/stocks/popular"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
    }

    @ParameterizedTest
    @EnumSource(value = ErrorCode.class, names = {"POPULAR_RANKING_NOT_READY", "POPULAR_RANKING_UNAVAILABLE"})
    void returnsUnavailableWithoutPreviousRanking(ErrorCode code) throws Exception {
        when(service.getSnapshot()).thenThrow(new BusinessException(code));

        mvc.perform(get("/api/stocks/popular"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data").value(nullValue()))
                .andExpect(jsonPath("$.error.code").value(code.name()));
    }
}
