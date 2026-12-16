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
        when(api.get(eq(credential), eq("005930"), eq(interval), eq(BASE), eq(Optional.empty()), any(), any()))
                .thenReturn(page(key, recent, firstOlderRow));
        when(api.get(eq(credential), eq("005930"), eq(interval), eq(BASE), eq(key), any(), any()))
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
        verify(api).get(eq(credential), eq("005930"), eq(interval), eq(BASE), eq(Optional.empty()), any(), any());
        verify(api).get(eq(credential), eq("005930"), eq(interval), eq(BASE), eq(key), any(), any());
        verifyNoMoreInteractions(api);
    }

    @Test
    @DisplayName("반복 연속조회 키를 이력의 끝으로 처리하지 않는다")
    void adjustedPage_rejectsRepeatedContinuationKey() {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        var key = Optional.of("repeat");
        when(api.get(eq(credential), eq("005930"), eq(Interval.DAY), eq(BASE), eq(Optional.empty()), any(), any()))
                .thenReturn(page(key, BASE));
        when(api.get(eq(credential), eq("005930"), eq(Interval.DAY), eq(BASE), eq(key), any(), any()))
                .thenReturn(page(key, BASE.minusDays(1)));

        // when & then
        assertThatThrownBy(() -> adapter.adjustedPage(7, "005930", Interval.DAY, BASE,
                BASE.minusDays(5), BASE, AdjustedPosition.start(), () -> true))
                .isInstanceOf(KiwoomException.class);
    }

    @Test
    @DisplayName("완료 헤더가 없는 날짜 응답을 정상 소진으로 처리하지 않는다")
    void adjustedPage_rejectsMissingEndEvidence_beforeCertifyingCoverage() {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        var result = page(Optional.empty(), BASE);
        when(api.get(eq(credential), eq("005930"), eq(Interval.DAY), eq(BASE), eq(Optional.empty()), any(), any()))
                .thenReturn(new KiwoomPage(result.body(), Optional.empty(), false));

        // when & then
        assertThatThrownBy(() -> adapter.adjustedPage(7, "005930", Interval.DAY, BASE,
                BASE.minusDays(2), BASE, AdjustedPosition.start(), () -> true))
                .isInstanceOf(KiwoomException.class);
    }

    @Test
    @DisplayName("공급자 이력 끝 이전을 확인된 거래 없음으로 간주하지 않는다")
    void adjustedPage_reportsCheckedFloorOnExplicitEnd() {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        var oldest = BASE.minusDays(2);
        when(api.get(eq(credential), eq("005930"), eq(Interval.DAY), eq(BASE), eq(Optional.empty()), any(), any()))
                .thenReturn(page(Optional.empty(), BASE, oldest));

        // when
        var result = adapter.adjustedPage(7, "005930", Interval.DAY, BASE,
                BASE.minusDays(10), BASE, AdjustedPosition.start(), () -> true);

        // then
        assertThat(result.checkedFrom()).isEqualTo(oldest);
        assertThat(result.exhausted()).isTrue();
    }

    @Test
    @DisplayName("8페이지까지 목표 구간에 도달하지 못하면 일부 봉을 성공으로 반환하지 않는다")
    void adjustedPage_rejectsUncoveredWindow_atPageLimit() {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        for (int i = 0; i < 8; i++) {
            Optional<String> cursor = i == 0 ? Optional.empty() : Optional.of("page-" + i);
            when(api.get(eq(credential), eq("005930"), eq(Interval.DAY), eq(BASE), eq(cursor), any(), any()))
                    .thenReturn(page(Optional.of("page-" + (i + 1)), BASE.minusDays(i)));
        }

        // when & then
        assertThatThrownBy(() -> adapter.adjustedPage(7, "005930", Interval.DAY, BASE,
                BASE.minusDays(20), BASE, AdjustedPosition.start(), () -> true))
                .isInstanceOf(KiwoomException.class);
        verify(api, org.mockito.Mockito.times(8))
                .get(eq(credential), eq("005930"), eq(Interval.DAY), eq(BASE), any(), any(), any());
    }

    @ParameterizedTest
    @EnumSource(value = Interval.class, names = {"SECOND", "MINUTE", "HOUR"})
    @DisplayName("과거 탐색은 첫 응답의 확정 봉을 즉시 반환하고 경계 봉은 다음 요청에서 완성한다")
    void intradayPage_returnsConfirmedBarsBeforeNextCall_whenBoundaryBarIsPending(Interval interval) {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        var source = interval.tickBased() ? Interval.SECOND : interval;
        var key = Optional.of("more");
        var body = JsonMapper.builder().build().createObjectNode();
        var rows = body.putArray("result_list");
        for (String time : java.util.List.of("20180504100000", "20180504090000")) {
            rows.addObject().put("cntr_tm", time).put("trde_qty", 5).put("open_pric", 105)
                    .put("high_pric", 105).put("low_pric", 105).put("cur_prc", 105);
        }
        when(api.get(eq(credential), eq("005930"), eq(source), eq(BASE), eq(Optional.empty()), any(), any()))
                .thenReturn(new KiwoomPage(body, key));
        when(api.get(eq(credential), eq("005930"), eq(source), eq(BASE), eq(key), any(), any()))
                .thenReturn(tickPage(Optional.empty(), "20180504090000", 100, 2));

        // when
        var first = adapter.intradayPage(7, "005930", interval, BASE.atStartOfDay(), BASE.atTime(11, 0),
                Optional.empty(), () -> true);

        // then
        verify(api, org.mockito.Mockito.never()).get(eq(credential), eq("005930"), eq(source), eq(BASE), eq(key), any(), any());
        assertThat(first.rows()).extracting(Row::time).containsExactly(BASE.atTime(10, 0));
        assertThat(first.coveredFrom()).isEqualTo(BASE.atTime(9, 0, 1));
        var next = adapter.intradayPage(7, "005930", interval, BASE.atStartOfDay(), first.rows().get(0).time(),
                first.next(), () -> true);
        assertThat(next.rows()).singleElement().satisfies(row -> {
            assertThat(row.time()).isEqualTo(BASE.atTime(9, 0));
            assertThat(row.volume()).isEqualTo(interval.tickBased() ? 7 : 5);
            assertThat(row.open()).isEqualByComparingTo(interval.tickBased() ? "100" : "105");
            assertThat(row.close()).isEqualByComparingTo("105");
        });
        assertThat(next.exhausted()).isTrue();
    }

    @Test
    @DisplayName("연속조회 페이지에 걸쳐 있는 같은 초의 마지막 체결까지 합친다")
    void tickPage_aggregatesSameSecond_acrossContinuation() {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        var continuation = Optional.of("ticks");
        when(api.get(eq(credential), eq("005930"), eq(Interval.SECOND), eq(BASE), eq(Optional.empty()), any(), any()))
                .thenReturn(tickPage(continuation, "20180504090002", 105, 5));
        when(api.get(eq(credential), eq("005930"), eq(Interval.SECOND), eq(BASE), eq(continuation), any(), any()))
                .thenReturn(tickPage(Optional.empty(), "20180504090002", 100, 2));

        // when
        var result = adapter.tickPage(7, "005930", BASE.atTime(9, 0), BASE.atTime(9, 0, 3),
                Optional.empty(), () -> true);

        // then
        assertThat(result.rows()).singleElement().satisfies(row -> {
            assertThat(row.open()).isEqualByComparingTo("100");
            assertThat(row.close()).isEqualByComparingTo("105");
            assertThat(row.volume()).isEqualTo(7);
        });
        assertThat(result.exhausted()).isTrue();
    }

    @Test
    @DisplayName("호출 제한 뒤 연속조회 키를 유지하고 정상 빈 마지막 페이지에서 보류한 초만 확정한다")
    void tickPage_preservesCursorAndCertifiesPendingSecond_afterThrottledPage() {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        var key = Optional.of("ticks");
        var from = BASE.atTime(9, 0);
        var before = BASE.atTime(9, 0, 3);
        when(api.get(eq(credential), eq("005930"), eq(Interval.SECOND), eq(BASE), eq(Optional.empty()), any(), any()))
                .thenReturn(tickPage(key, "20180504090002", 105, 5));
        var denied = org.assertj.core.api.Assertions.catchThrowableOfType(
                KiwoomException.class, () -> KiwoomException.check(false, 1700));
        when(api.get(eq(credential), eq("005930"), eq(Interval.SECOND), eq(BASE), eq(key), any(), any()))
                .thenThrow(denied).thenReturn(page(Optional.empty()));

        // when
        var limited = adapter.tickPage(7, "005930", from, before, Optional.empty(), () -> true);
        var completed = adapter.tickPage(7, "005930", from, before, limited.next(), () -> true);

        // then
        assertThat(limited.exhausted()).isFalse();
        assertThat(limited.rows()).isEmpty();
        assertThat(completed.exhausted()).isTrue();
        assertThat(completed.coveredFrom()).isEqualTo(before.minusSeconds(1));
        assertThat(completed.coveredThrough()).isEqualTo(before);
        assertThat(completed.rows()).hasSize(1);
    }

    @ParameterizedTest
    @EnumSource(value = Interval.class, names = {"MINUTE", "HOUR"})
    @DisplayName("분·시봉 연속조회는 원래 기준일을 쓰고 중복 봉의 거래량을 합치지 않는다")
    void intradayPage_keepsRequestDate_andDeduplicatesCandles(Interval interval) {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        var key = Optional.of("intraday");
        var from = BASE.minusDays(1).atTime(9, 0);
        var before = BASE.atTime(9, 1);
        when(api.get(eq(credential), eq("005930"), eq(interval), eq(BASE), eq(Optional.empty()), any(), any()))
                .thenReturn(tickPage(key, "20180503090000", 105, 5));
        var denied = org.assertj.core.api.Assertions.catchThrowableOfType(
                KiwoomException.class, () -> KiwoomException.check(false, 1700));
        when(api.get(eq(credential), eq("005930"), eq(interval), eq(BASE), eq(key), any(), any()))
                .thenThrow(denied).thenReturn(tickPage(Optional.empty(), "20180503090000", 105, 5));

        // when
        var first = adapter.intradayPage(7, "005930", interval, from, before, Optional.empty(), () -> true);
        var completed = adapter.intradayPage(7, "005930", interval, from, BASE.minusDays(1).atTime(9, 1),
                first.next(), () -> true);

        // then
        assertThat(completed.rows()).singleElement().satisfies(row -> assertThat(row.volume()).isEqualTo(5));
        verify(api, org.mockito.Mockito.times(2)).get(eq(credential), eq("005930"), eq(interval), eq(BASE), eq(key), any(), any());
    }

    @Test
    @DisplayName("첫 응답이 비어 있어도 정상 소진만 기록하고 전체 구간을 무거래로 확정하지 않는다")
    void tickPage_reportsExplicitEnd_withoutClaimingUnseenRange() {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        when(api.get(eq(credential), eq("005930"), eq(Interval.SECOND), eq(BASE), eq(Optional.empty()), any(), any()))
                .thenReturn(page(Optional.empty()));

        // when
        var result = adapter.tickPage(7, "005930", BASE.atTime(9, 0), BASE.atTime(9, 1), Optional.empty(), () -> true);

        // then
        assertThat(result.exhausted()).isTrue();
        assertThat(result.coveredFrom()).isNull();
        assertThat(result.coveredThrough()).isNull();
    }

    @Test
    @DisplayName("종료 헤더를 확인하지 못하면 틱 이력을 확정하지 않는다")
    void tickPage_rejectsMissingEndEvidence_beforeCertifyingCoverage() {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        var page = tickPage(Optional.empty(), "20180504090002", 100, 5);
        when(api.get(eq(credential), eq("005930"), eq(Interval.SECOND), eq(BASE), eq(Optional.empty()), any(), any()))
                .thenReturn(new KiwoomPage(page.body(), Optional.empty(), false));

        // when
        var action = org.assertj.core.api.Assertions.catchThrowable(() -> adapter.tickPage(7, "005930",
                BASE.atTime(9, 0), BASE.atTime(9, 0, 3), Optional.empty(), () -> true));

        // then
        assertThat(action).isInstanceOf(KiwoomException.class);
    }

    private static KiwoomPage tickPage(Optional<String> key, String time, long price, long volume) {
        var result = JsonMapper.builder().build().createObjectNode();
        result.putArray("result_list").addObject().put("cntr_tm", time).put("trde_qty", volume)
                .put("open_pric", price).put("high_pric", price).put("low_pric", price).put("cur_prc", price);
        return new KiwoomPage(result, key);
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
