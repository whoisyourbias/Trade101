package com.trade101.domain.stock.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.trade101.domain.stock.gateway.StockMasterGateway;
import com.trade101.domain.stock.gateway.StockMasterGateway.Page;
import com.trade101.domain.stock.gateway.StockMasterGateway.Stock;
import com.trade101.domain.stock.service.StockMasterCollector.CollectionResult;
import com.trade101.domain.stock.service.StockSearchCatalog.Entry;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StockMasterCollectorTest {
    private static final Instant LOADED_AT = Instant.parse("2026-12-18T22:30:00Z");

    private final StockMasterGateway stockMasterGateway = mock(StockMasterGateway.class);
    private final StockMasterCollector collector = new StockMasterCollector(stockMasterGateway);

    @Test
    @DisplayName("코스피 여러 페이지와 코스닥 목록을 끝까지 받아 시장을 표시한 하나의 목록으로 합친다")
    void collect_mergesAllPagesWithMarket_multiPageKospiAndKosdaq() {
        // given
        when(stockMasterGateway.getPage("0", Optional.empty()))
                .thenReturn(page(Optional.of("k2"), new Stock("005930", "삼성전자")));
        when(stockMasterGateway.getPage("0", Optional.of("k2")))
                .thenReturn(page(Optional.of("k3"), new Stock("000660", "SK하이닉스")));
        when(stockMasterGateway.getPage("0", Optional.of("k3")))
                .thenReturn(page(Optional.empty(), new Stock("066570", "LG전자")));
        when(stockMasterGateway.getPage("10", Optional.empty()))
                .thenReturn(page(Optional.empty(), new Stock("0015G0", "그린광학"), new Stock("035720", "카카오")));

        // when
        CollectionResult result = collector.collect(LOADED_AT);

        // then
        assertThat(result.catalog().entries())
                .extracting(entry -> entry.stockCode() + ":" + entry.market())
                .containsExactly("000660:KOSPI", "0015G0:KOSDAQ", "005930:KOSPI", "035720:KOSDAQ", "066570:KOSPI");
        assertThat(result.catalog().loadedAt()).isEqualTo(LOADED_AT);
        assertThat(result.stockCountByMarket())
                .containsEntry(StockMarket.KOSPI, 3)
                .containsEntry(StockMarket.KOSDAQ, 2);
        var order = inOrder(stockMasterGateway);
        order.verify(stockMasterGateway).getPage("0", Optional.empty());
        order.verify(stockMasterGateway).getPage("0", Optional.of("k2"));
        order.verify(stockMasterGateway).getPage("0", Optional.of("k3"));
        order.verify(stockMasterGateway).getPage("10", Optional.empty());
    }

    @Test
    @DisplayName("한 시장이라도 호출에 실패하면 수집 전체를 실패로 처리한다")
    void collect_throwsException_kosdaqCallFails() {
        // given
        when(stockMasterGateway.getPage("0", Optional.empty()))
                .thenReturn(page(Optional.empty(), new Stock("005930", "삼성전자")));
        when(stockMasterGateway.getPage("10", Optional.empty()))
                .thenThrow(new BusinessException(ErrorCode.KIWOOM_UPSTREAM_ERROR));

        // when & then
        assertThatThrownBy(() -> collector.collect(LOADED_AT)).isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("두 시장 모두 종목이 0건이면 수집을 실패로 처리한다")
    void collect_throwsException_noStocks() {
        // given
        when(stockMasterGateway.getPage(any(), eq(Optional.empty()))).thenReturn(page(Optional.empty()));

        // when & then
        assertThatThrownBy(() -> collector.collect(LOADED_AT)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("같은 연속조회 키가 반복되면 수집을 실패로 처리한다")
    void collect_throwsException_nextKeyRepeats() {
        // given
        when(stockMasterGateway.getPage("0", Optional.empty()))
                .thenReturn(page(Optional.of("same"), new Stock("005930", "삼성전자")));
        when(stockMasterGateway.getPage("0", Optional.of("same")))
                .thenReturn(page(Optional.of("same"), new Stock("000660", "SK하이닉스")));

        // when & then
        assertThatThrownBy(() -> collector.collect(LOADED_AT))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("반복");
    }

    @Test
    @DisplayName("한 시장의 연속조회가 100페이지를 넘으면 수집을 실패로 처리한다")
    void collect_throwsException_pagesExceedLimit() {
        // given
        when(stockMasterGateway.getPage(eq("0"), any())).thenAnswer(invocation -> {
            Optional<String> nextKey = invocation.getArgument(1);
            int pageNumber = nextKey.map(Integer::parseInt).orElse(0) + 1;
            return page(Optional.of(String.valueOf(pageNumber)), new Stock(String.format("%06d", pageNumber), "종목"));
        });

        // when & then
        assertThatThrownBy(() -> collector.collect(LOADED_AT))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("100");
        verify(stockMasterGateway, times(StockMasterCollector.MAX_PAGES_PER_MARKET)).getPage(eq("0"), any());
    }

    @Test
    @DisplayName("두 시장에 같은 종목코드가 있으면 먼저 수집한 코스피 항목만 남는다")
    void collect_keepsKospiEntry_duplicateCodeAcrossMarkets() {
        // given
        when(stockMasterGateway.getPage("0", Optional.empty()))
                .thenReturn(page(Optional.empty(), new Stock("005930", "삼성전자")));
        when(stockMasterGateway.getPage("10", Optional.empty()))
                .thenReturn(page(Optional.empty(), new Stock("005930", "중복")));

        // when
        CollectionResult result = collector.collect(LOADED_AT);

        // then
        assertThat(result.catalog().entries()).extracting(Entry::market).containsExactly(StockMarket.KOSPI);
    }

    private static Page page(Optional<String> nextKey, Stock... stocks) {
        return new Page(List.of(stocks), nextKey);
    }
}
