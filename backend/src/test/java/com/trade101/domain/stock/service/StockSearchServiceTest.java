package com.trade101.domain.stock.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.trade101.domain.stock.dto.StockSearchResponse;
import com.trade101.domain.stock.gateway.StockMasterGateway.Stock;
import com.trade101.domain.stock.service.StockMasterCollector.CollectionResult;
import com.trade101.domain.stock.service.StockSearchCatalog.Listing;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Clock;
import java.util.Arrays;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.Trigger;
import org.springframework.scheduling.support.SimpleTriggerContext;

class StockSearchServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-18T00:00:00Z");

    private final StockMasterCollector stockMasterCollector = mock(StockMasterCollector.class);
    private final TaskScheduler stockSearchTaskScheduler = mock(TaskScheduler.class);
    private final ScheduledFuture<?> retryFuture = mock(ScheduledFuture.class);
    private final StockSearchService service = new StockSearchService(stockMasterCollector, stockSearchTaskScheduler,
            Clock.fixed(NOW, ZoneOffset.UTC));

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\t"})
    @DisplayName("검색어가 비었거나 공백뿐이면 목록 준비 여부와 관계없이 INVALID_INPUT을 던진다")
    void search_throwsInvalidInput_blankQuery(String query) {
        // given
        // 목록을 한 번도 적재하지 않은 상태다.

        // when & then
        assertErrorCode(() -> service.search(query), ErrorCode.INVALID_INPUT);
    }

    @Test
    @DisplayName("검색어가 null이면 INVALID_INPUT을 던진다")
    void search_throwsInvalidInput_nullQuery() {
        // given
        String query = null;

        // when & then
        assertErrorCode(() -> service.search(query), ErrorCode.INVALID_INPUT);
    }

    @Test
    @DisplayName("최초 적재 전 유효한 검색어로 검색하면 STOCK_SEARCH_NOT_READY를 던진다")
    void search_throwsNotReady_beforeFirstLoad() {
        // given
        String query = "삼성전";

        // when & then
        assertErrorCode(() -> service.search(query), ErrorCode.STOCK_SEARCH_NOT_READY);
    }

    @Test
    @DisplayName("시작하면 즉시 적재 1회와 매일 07:30(한국 시간) 갱신을 예약한다")
    void start_schedulesImmediateLoadAndDailyRefresh_applicationReady() {
        // given
        ArgumentCaptor<Trigger> trigger = ArgumentCaptor.forClass(Trigger.class);

        // when
        service.start();
        service.start();

        // then
        verify(stockSearchTaskScheduler, times(1)).schedule(any(Runnable.class), eq(NOW));
        verify(stockSearchTaskScheduler, times(1)).schedule(any(Runnable.class), trigger.capture());
        SimpleTriggerContext context = new SimpleTriggerContext(Clock.fixed(NOW, ZoneOffset.UTC));
        assertThat(trigger.getValue().nextExecution(context)).isEqualTo(Instant.parse("2026-12-18T22:30:00Z"));
    }

    @Test
    @DisplayName("적재에 성공하면 검색 결과를 반환하고 검색 중에는 수집기를 호출하지 않는다")
    void search_returnsResultsWithoutCollecting_afterSuccessfulLoad() {
        // given
        when(stockMasterCollector.collect(NOW)).thenReturn(collected(new Stock("005930", "삼성전자")));
        service.refresh();

        // when
        StockSearchResponse response = service.search("삼성전");
        service.search("005930");

        // then
        assertThat(response.items()).singleElement().satisfies(item -> {
            assertThat(item.stockCode()).isEqualTo("005930");
            assertThat(item.stockName()).isEqualTo("삼성전자");
            assertThat(item.market()).isEqualTo("KOSPI");
        });
        verify(stockMasterCollector, times(1)).collect(any());
        verify(stockSearchTaskScheduler, never()).schedule(any(Runnable.class), any(Instant.class));
    }

    @Test
    @DisplayName("갱신이 실패하면 기존 목록을 유지하고 5분 뒤 재시도를 예약한다")
    void refresh_keepsPreviousCatalogAndSchedulesRetry_refreshFails() {
        // given
        when(stockMasterCollector.collect(NOW))
                .thenReturn(collected(new Stock("005930", "삼성전자")))
                .thenThrow(new BusinessException(ErrorCode.KIWOOM_UPSTREAM_ERROR));
        service.refresh();

        // when
        service.refresh();

        // then
        assertThat(service.search("삼성전").items()).extracting(StockSearchResponse.Item::stockCode)
                .containsExactly("005930");
        verify(stockSearchTaskScheduler).schedule(any(Runnable.class), eq(NOW.plus(StockSearchService.RETRY_DELAY)));
    }

    @Test
    @DisplayName("최초 적재가 실패하면 503을 유지하고 5분 뒤 재시도를 예약한다")
    void refresh_staysNotReadyAndSchedulesRetry_firstLoadFails() {
        // given
        when(stockMasterCollector.collect(NOW)).thenThrow(new IllegalStateException("수집한 종목이 없습니다."));

        // when
        service.refresh();

        // then
        assertErrorCode(() -> service.search("삼성전"), ErrorCode.STOCK_SEARCH_NOT_READY);
        verify(stockSearchTaskScheduler).schedule(any(Runnable.class), eq(NOW.plus(StockSearchService.RETRY_DELAY)));
    }

    @Test
    @DisplayName("재시도가 대기 중일 때 다시 실패해도 대기 재시도는 1건만 유지한다")
    void refresh_keepsSinglePendingRetry_failsWhileRetryPending() {
        // given
        when(stockMasterCollector.collect(NOW)).thenThrow(new IllegalStateException("실패"));
        doReturnRetryFuture();
        service.refresh();

        // when
        service.refresh();

        // then
        verify(stockSearchTaskScheduler, times(1)).schedule(any(Runnable.class), any(Instant.class));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("재시도가 대기 중일 때 다시 실패하면 로그에 대기 중인 재시도 예정 시각을 남긴다")
    void refresh_logsPendingRetryTime_failsWhileRetryPending(CapturedOutput output) {
        // given
        when(stockMasterCollector.collect(NOW)).thenThrow(new IllegalStateException("실패"));
        doReturnRetryFuture();
        service.refresh();

        // when
        service.refresh();

        // then
        String expectedRetryAt = "retryAt=" + NOW.plus(StockSearchService.RETRY_DELAY);
        assertThat(output.getOut().split(expectedRetryAt, -1)).hasSize(3);
        assertThat(output.getOut()).doesNotContain("retryAt=null");
    }

    @Test
    @DisplayName("재시도가 실행돼 다시 실패하면 다음 재시도를 예약한다")
    void retry_schedulesNextRetry_retryFails() {
        // given
        when(stockMasterCollector.collect(NOW)).thenThrow(new IllegalStateException("실패"));
        ArgumentCaptor<Runnable> retry = ArgumentCaptor.forClass(Runnable.class);
        doReturnRetryFuture();
        service.refresh();
        verify(stockSearchTaskScheduler).schedule(retry.capture(), any(Instant.class));

        // when
        retry.getValue().run();

        // then
        verify(stockSearchTaskScheduler, times(2)).schedule(any(Runnable.class), any(Instant.class));
    }

    @Test
    @DisplayName("재시도가 대기 중일 때 갱신에 성공하면 대기 재시도를 취소한다")
    void refresh_cancelsPendingRetry_succeedsWhileRetryPending() {
        // given
        when(stockMasterCollector.collect(NOW))
                .thenThrow(new IllegalStateException("실패"))
                .thenReturn(collected(new Stock("005930", "삼성전자")));
        doReturnRetryFuture();
        service.refresh();

        // when
        service.refresh();

        // then
        verify(retryFuture).cancel(false);
        assertThat(service.search("005930").items()).hasSize(1);
    }

    @Test
    @DisplayName("검색은 수집기와 스케줄러를 호출하지 않는다")
    void search_doesNotCallCollector_catalogReplaced() {
        // given
        service.replaceCatalog(StockSearchCatalog.of(
                List.of(new Listing(StockMarket.KOSDAQ, new Stock("0015G0", "그린광학"))), NOW));

        // when
        StockSearchResponse response = service.search("0015g0");

        // then
        assertThat(response.items()).extracting(StockSearchResponse.Item::market).containsExactly("KOSDAQ");
        verifyNoInteractions(stockMasterCollector, stockSearchTaskScheduler);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void doReturnRetryFuture() {
        when(stockSearchTaskScheduler.schedule(any(Runnable.class), any(Instant.class))).thenReturn((ScheduledFuture) retryFuture);
    }

    private static CollectionResult collected(Stock... stocks) {
        List<Listing> listings = Arrays.stream(stocks).map(stock -> new Listing(StockMarket.KOSPI, stock)).toList();
        return new CollectionResult(StockSearchCatalog.of(listings, NOW), Map.of(StockMarket.KOSPI, stocks.length));
    }

    private static void assertErrorCode(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class, failure ->
                assertThat(failure.getErrorCode()).isEqualTo(code));
    }
}
