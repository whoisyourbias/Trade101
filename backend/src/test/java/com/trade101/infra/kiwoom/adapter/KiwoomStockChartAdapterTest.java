package com.trade101.infra.kiwoom.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.domain.stock.gateway.StockChartGateway.AdjustedPosition;
import com.trade101.domain.stock.gateway.StockChartGateway.Row;
import com.trade101.infra.kiwoom.api.stock.KiwoomStockChartApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.client.KiwoomPage;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.json.JsonMapper;

class KiwoomStockChartAdapterTest {
    private static final LocalDate BASE = LocalDate.of(2018, 5, 4);
    private final KiwoomStockChartApi api = mock(KiwoomStockChartApi.class);
    private final KiwoomCredentialProvider credentials = mock(KiwoomCredentialProvider.class);
    private final KiwoomCredential credential = new KiwoomCredential("app", "secret");
    private final KiwoomStockChartAdapter adapter = new KiwoomStockChartAdapter(api, credentials);

    @ParameterizedTest
    @EnumSource(value = Interval.class, names = {"DAY", "WEEK", "MONTH"})
    @DisplayName("과거 조회는 기준일을 고정하고 화면 경계에서 남은 봉을 소진한 뒤 연속조회한다")
    void adjustedPage_keepsBasisAndRemainder_acrossWindows(Interval interval) {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        LocalDate split = LocalDate.of(2018, 4, 16);
        LocalDate older = LocalDate.of(2018, 4, 9);
        LocalDate earliest = LocalDate.of(2018, 3, interval == Interval.WEEK ? 5 : 1);
        LocalDate firstFrom = interval == Interval.MONTH ? BASE.withDayOfMonth(1) : split;
        LocalDate nextFrom = interval == Interval.MONTH ? LocalDate.of(2018, 4, 1) : older;
        LocalDate firstOlderRow = interval == Interval.MONTH ? LocalDate.of(2018, 4, 2) : older;
        LocalDate recent = interval == Interval.MONTH ? LocalDate.of(2018, 5, 2) : split;
        var key = Optional.of("continuation");
        when(api.get(eq(credential), eq("005930"), eq(interval), eq(BASE), eq(Optional.empty()), any()))
                .thenReturn(page(key, recent, firstOlderRow));
        when(api.get(eq(credential), eq("005930"), eq(interval), eq(BASE), eq(key), any()))
                .thenReturn(page(Optional.empty(), firstOlderRow, earliest));

        // when
        var first = adapter.adjustedPage(7, "005930", interval, BASE, firstFrom, BASE,
                AdjustedPosition.start(), () -> true);
        var second = adapter.adjustedPage(7, "005930", interval, BASE, nextFrom, firstFrom.minusDays(1),
                first.next().orElseThrow(), () -> true);
        var third = adapter.adjustedPage(7, "005930", interval, BASE, earliest, nextFrom.minusDays(1),
                second.next().orElseThrow(), () -> true);

        // then
        assertThat(first.rows()).extracting(Row::date).containsExactly(recent);
        assertThat(second.rows()).extracting(Row::date).containsExactly(firstOlderRow);
        assertThat(second.rows()).extracting(Row::close).containsExactly(BigDecimal.valueOf(53000));
        assertThat(third.rows()).extracting(Row::date).containsExactly(earliest);
        assertThat(third.next()).isEmpty();
        verify(api).get(eq(credential), eq("005930"), eq(interval), eq(BASE), eq(Optional.empty()), any());
        verify(api).get(eq(credential), eq("005930"), eq(interval), eq(BASE), eq(key), any());
        verifyNoMoreInteractions(api);
    }

    @Test
    @DisplayName("반복 연속조회 키를 이력의 끝으로 처리하지 않는다")
    void adjustedPage_rejectsRepeatedContinuationKey() {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        var key = Optional.of("repeat");
        when(api.get(eq(credential), eq("005930"), eq(Interval.DAY), eq(BASE), eq(Optional.empty()), any()))
                .thenReturn(page(key, BASE));
        when(api.get(eq(credential), eq("005930"), eq(Interval.DAY), eq(BASE), eq(key), any()))
                .thenReturn(page(key, BASE.minusDays(1)));

        // when & then
        assertThatThrownBy(() -> adapter.adjustedPage(7, "005930", Interval.DAY, BASE,
                BASE.minusDays(5), BASE, AdjustedPosition.start(), () -> true))
                .isInstanceOf(KiwoomException.class);
    }

    @Test
    @DisplayName("8페이지까지 목표 구간에 도달하지 못하면 일부 봉을 성공으로 반환하지 않는다")
    void adjustedPage_rejectsUncoveredWindow_atPageLimit() {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        for (int i = 0; i < 8; i++) {
            Optional<String> cursor = i == 0 ? Optional.empty() : Optional.of("page-" + i);
            when(api.get(eq(credential), eq("005930"), eq(Interval.DAY), eq(BASE), eq(cursor), any()))
                    .thenReturn(page(Optional.of("page-" + (i + 1)), BASE.minusDays(i)));
        }

        // when & then
        assertThatThrownBy(() -> adapter.adjustedPage(7, "005930", Interval.DAY, BASE,
                BASE.minusDays(20), BASE, AdjustedPosition.start(), () -> true))
                .isInstanceOf(KiwoomException.class);
        verify(api, org.mockito.Mockito.times(8))
                .get(eq(credential), eq("005930"), eq(Interval.DAY), eq(BASE), any(), any());
    }

    private static KiwoomPage page(Optional<String> next, LocalDate... dates) {
        var result = JsonMapper.builder().build().createObjectNode();
        var rows = result.putArray("result_list");
        for (LocalDate date : dates) {
            rows.addObject().put("dt", date.format(DateTimeFormatter.BASIC_ISO_DATE)).put("trde_qty", "120")
                    .put("open_pric", "52000").put("high_pric", "55000").put("low_pric", "51000")
                    .put("cur_prc", "53000");
        }
        return new KiwoomPage(result, next);
    }
}
