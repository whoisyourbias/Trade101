package com.trade101.domain.stock.controller;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.trade101.domain.stock.dto.StockSearchResponse;
import com.trade101.domain.stock.service.StockSearchService;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(StockSearchController.class)
class StockSearchControllerTest {

    @Autowired MockMvc mvc;
    @MockitoBean StockSearchService stockSearchService;

    @Test
    @DisplayName("로그인하지 않아도 검색어에 일치하는 종목을 반환한다")
    void search_returnsMatchingStocks_anonymous() throws Exception {
        // given
        when(stockSearchService.search("삼성전")).thenReturn(new StockSearchResponse(List.of(
                new StockSearchResponse.Item("005930", "삼성전자", "KOSPI"))));

        // when
        var response = mvc.perform(get("/api/stocks/search").param("q", "삼성전"));

        // then
        response.andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.items[0].stockCode").value("005930"))
                .andExpect(jsonPath("$.data.items[0].stockName").value("삼성전자"))
                .andExpect(jsonPath("$.data.items[0].market").value("KOSPI"))
                .andExpect(jsonPath("$.error").value(nullValue()));
    }

    @Test
    @DisplayName("검색어 매개변수가 없으면 400 INVALID_INPUT을 반환한다")
    void search_returnsBadRequest_queryMissing() throws Exception {
        // given
        var request = get("/api/stocks/search");

        // when
        var response = mvc.perform(request);

        // then
        response.andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }

    @Test
    @DisplayName("일치하는 종목이 없으면 200과 빈 목록을 반환한다")
    void search_returnsEmptyItems_noMatch() throws Exception {
        // given
        when(stockSearchService.search("없는종목")).thenReturn(new StockSearchResponse(List.of()));

        // when
        var response = mvc.perform(get("/api/stocks/search").param("q", "없는종목"));

        // then
        response.andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isArray())
                .andExpect(jsonPath("$.data.items").isEmpty());
    }

    @Test
    @DisplayName("종목 목록을 아직 적재하지 못했으면 503 STOCK_SEARCH_NOT_READY를 반환한다")
    void search_returnsServiceUnavailable_catalogNotReady() throws Exception {
        // given
        when(stockSearchService.search("삼성전")).thenThrow(new BusinessException(ErrorCode.STOCK_SEARCH_NOT_READY));

        // when
        var response = mvc.perform(get("/api/stocks/search").param("q", "삼성전"));

        // then
        response.andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("STOCK_SEARCH_NOT_READY"));
    }
}
