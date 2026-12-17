package com.trade101.domain.stock.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.domain.stock.gateway.StockChartGateway;
import com.trade101.domain.stock.repository.StockChartHistoryRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class StockChartHistoryServiceTest {
    @Test
    @DisplayName("저장 세대가 변경되면 이전 세대의 연속조회 위치를 전달하지 않는다")
    void fillIntraday_discardsPreviousCursor_afterGenerationChange() throws java.io.IOException {
        // given
        var repository = mock(StockChartHistoryRepository.class);
        var gateway = mock(StockChartGateway.class);
        var now = Instant.parse("2026-12-15T06:31:00Z");
        var history = new StockChartHistoryService(repository, gateway, new KrxTradingCalendar(new JsonMapper()),
                Clock.fixed(now, ZoneOffset.UTC), "mock");
        var key = history.series("005930", Interval.SECOND, null);
        when(repository.version(key)).thenReturn(new StockChartHistoryRepository.Version(2, 1, null, false));
        var cursor = new StockChartHistoryService.HistoryCursor(1,
                new StockChartGateway.TickPosition("old", null, null, Set.of("old")));
        when(gateway.tickPage(eq(1L), eq("005930"), any(), any(), any(), any()))
                .thenReturn(new StockChartGateway.TickPage(List.of(), null, null, Optional.empty(), true));

        // when
        history.fillIntraday(1L, "005930", Interval.SECOND, null, now.minusSeconds(300), now.minusSeconds(120),
                cursor, false, () -> true);

        // then
        verify(gateway).tickPage(eq(1L), eq("005930"), any(), any(), eq(Optional.empty()), any());
    }
}
