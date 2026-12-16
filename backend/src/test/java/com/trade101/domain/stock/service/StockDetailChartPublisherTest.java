package com.trade101.domain.stock.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.trade101.domain.stock.service.StockDetailChartPublisher.Bar;
import com.trade101.domain.stock.service.StockDetailSelectionService.Sync;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StockDetailChartPublisherTest {
    private final StockDetailSelectionService selections = mock(StockDetailSelectionService.class);
    private final StockDetailChartPublisher publisher = new StockDetailChartPublisher(selections);
    private final Sync sync = mock(Sync.class);

    @Test
    @DisplayName("일반적인 192봉의 직렬화 크기는 조각마다 한 번씩만 확인한다")
    void snapshot_sizesEachFullPartOnce() {
        // given
        var bars = bars(192);
        when(selections.size(eq(sync), eq("stock-detail-chart-part"), anyMap())).thenReturn(8192);

        // when
        boolean published = publisher.snapshot(sync, bars, 1, Instant.EPOCH);

        // then
        assertThat(published).isTrue();
        verify(selections, times(6)).size(eq(sync), eq("stock-detail-chart-part"), anyMap());
        verify(selections, times(6)).send(eq(sync), eq("stock-detail-chart-part"), anyMap(), any());
    }

    @Test
    @DisplayName("12KiB 경계까지 채우고 나머지 봉을 순서대로 보낸다")
    void snapshot_splitsAtByteLimit() {
        // given
        var bars = bars(25);
        var parts = new ArrayList<List<Bar>>();
        when(selections.size(eq(sync), eq("stock-detail-chart-part"), anyMap())).thenAnswer(call -> {
            Map<String, List<Bar>> payload = call.getArgument(2);
            return payload.get("bars").size() * 1024;
        });
        org.mockito.Mockito.doAnswer(call -> {
            Map<String, List<Bar>> payload = call.getArgument(2);
            parts.add(payload.get("bars"));
            return null;
        }).when(selections).send(eq(sync), eq("stock-detail-chart-part"), anyMap(), any());

        // when
        boolean published = publisher.snapshot(sync, bars, 1, Instant.EPOCH);

        // then
        assertThat(published).isTrue();
        assertThat(parts).extracting(List::size).containsExactly(12, 12, 1);
        assertThat(parts.stream().flatMap(List::stream).toList()).isEqualTo(bars);
    }

    @Test
    @DisplayName("한 봉도 들어가지 않는 경우 앞선 조각까지 전송하지 않는다")
    void snapshot_rejectsOversizedLastBarBeforeSending() {
        // given
        var bars = bars(33);
        when(selections.size(eq(sync), eq("stock-detail-chart-part"), anyMap())).thenReturn(8192, 12289);

        // when
        boolean published = publisher.snapshot(sync, bars, 1, Instant.EPOCH);

        // then
        assertThat(published).isFalse();
        verify(selections, never()).send(any(), any(), anyMap(), any());
    }

    private List<Bar> bars(int count) {
        var date = LocalDate.of(2026, 12, 15);
        return IntStream.range(0, count).mapToObj(i -> new Bar(date, date, BigDecimal.ONE, BigDecimal.ONE,
                BigDecimal.ONE, BigDecimal.ONE, i, "FINAL", Instant.EPOCH.plusSeconds(i))).toList();
    }
}
