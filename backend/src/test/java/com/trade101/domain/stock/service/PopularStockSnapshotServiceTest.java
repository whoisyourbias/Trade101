package com.trade101.domain.stock.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.trade101.global.time.CollectionDeadline;
import com.trade101.domain.stock.dto.PopularStockSnapshotResponse.QuoteStatus;
import com.trade101.domain.stock.dto.PopularStockSnapshotResponse.RankingStatus;
import com.trade101.domain.stock.gateway.PopularStockGateway;
import com.trade101.domain.stock.gateway.PopularStockGateway.Quote;
import com.trade101.domain.stock.gateway.PopularStockGateway.Ranking;
import com.trade101.domain.stock.gateway.PopularStockGateway.RankingPage;
import com.trade101.domain.stock.gateway.PopularStockGateway.RankingReadTimeout;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import com.trade101.domain.stock.gateway.StockTradeReceived;
import com.trade101.global.event.RealtimeEvent;
import com.trade101.global.event.EventAudience;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.scheduling.TaskScheduler;

class PopularStockSnapshotServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-06T01:00:00Z");
    private final PopularStockGateway gateway = mock(PopularStockGateway.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final TaskScheduler scheduler = mock(TaskScheduler.class);
    private final Clock clock = mock(Clock.class);
    private final AtomicLong nanoTime = new AtomicLong();
    private final PopularStockSnapshotService service = new PopularStockSnapshotService(
            gateway, meters, scheduler, clock, nanoTime::get);

    @AfterEach
    void closeResources() {
        service.stop();
        meters.close();
    }

    @Test
    @DisplayName("초기 조회보다 최신인 공용 체결은 부분 시세와 0을 그대로 사용한다")
    void getSnapshot_prefersLatestPublicTrade_newerThanRankingQuote() {
        // given
        when(clock.instant()).thenReturn(NOW);
        var row = new Ranking("005930", "삼성전자", 1, BigDecimal.TEN, BigDecimal.ZERO, null,
                LocalDateTime.parse("2026-12-06T10:00:00"));
        when(gateway.getRanking(eq(Optional.empty()), any())).thenReturn(new RankingPage(List.of(row), Optional.empty()));
        when(gateway.getQuotes(any(), any())).thenReturn(Map.of("005930", new Quote(BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE)));
        service.refresh();
        var trade = new StockTradeReceived("005930", "005930", StockTradeReceived.Exchange.KRX, null,
                BigDecimal.TEN, null, BigDecimal.ZERO, null, null, null, null);
        service.setLatestQuotes((audience, code) -> audience.equals(EventAudience.service()) && code.equals("005930")
                ? Optional.of(RealtimeEvent.of(audience, NOW.plusNanos(1), trade)) : Optional.empty());

        // when
        var item = service.getSnapshot().items().get(0);

        // then
        assertThat(item.quoteCheckedAt()).isEqualTo(NOW.plusNanos(1));
        assertThat(item.currentPrice()).isEqualTo(BigDecimal.TEN);
        assertThat(item.changeAmount()).isEqualTo(BigDecimal.ZERO);
        assertThat(item.changeRatePercent()).isNull();
        assertThat(item.quoteStatus()).isEqualTo(QuoteStatus.PARTIAL);
    }

    @Test
    @DisplayName("준비 이벤트가 반복되어도 수집을 한 번만 예약하고 종료 시 취소한다")
    void start_schedulesOnceAndCancelsOnStop_whenReadyEventRepeats() {
        // given
        var delay = Duration.ofSeconds(20);
        var task = mock(ScheduledFuture.class);
        doReturn(task).when(scheduler).scheduleWithFixedDelay(any(Runnable.class), eq(delay));

        // when
        service.start();
        service.start();
        service.stop();

        // then
        verify(scheduler).scheduleWithFixedDelay(any(Runnable.class), eq(delay));
        verify(task).cancel(true);
        verifyNoInteractions(gateway);
    }

    @Test
    @DisplayName("상위 20종목의 초기 시세를 한 번에 조회하고 종목별로 연결한다")
    void refresh_fetchesTopTwentyQuotesInOneCall_whenRankingHasMoreThanTwenty() {
        // given
        when(clock.instant()).thenReturn(NOW);
        var ranking = IntStream.iterate(21, rank -> rank - 1).limit(21)
                .mapToObj(rank -> new Ranking("%06d".formatted(rank), "종목 " + rank, rank, BigDecimal.valueOf(rank),
                        BigDecimal.ZERO, null, LocalDateTime.parse("2026-12-06T10:00:00"))).toList();
        var codes = IntStream.rangeClosed(1, 20).mapToObj(rank -> "%06d".formatted(rank)).toList();
        when(gateway.getRanking(eq(Optional.empty()), any(CollectionDeadline.class))).thenReturn(new RankingPage(ranking, Optional.empty()));
        when(gateway.getQuotes(eq(codes), any(CollectionDeadline.class))).thenAnswer(call -> {
            assertThat(service.getSnapshot().items()).allMatch(row -> row.quoteStatus() == QuoteStatus.PENDING);
            return IntStream.rangeClosed(1, 20).boxed().collect(Collectors.toMap(
                    rank -> "%06d".formatted(rank),
                    rank -> new Quote(BigDecimal.valueOf(100 + rank), BigDecimal.valueOf(rank - 1),
                            BigDecimal.valueOf(1 - rank))));
        });

        // when
        service.refresh();

        // then
        var expectedRanks = IntStream.rangeClosed(1, 20).boxed().toList();
        assertThat(service.getSnapshot().items()).extracting(row -> row.rank()).containsExactlyElementsOf(expectedRanks);
        assertThat(service.getSnapshot().items()).extracting(row -> row.referencePrice())
                .containsExactlyElementsOf(expectedRanks.stream().map(BigDecimal::valueOf).toList());
        assertThat(service.getSnapshot().items()).allSatisfy(row -> {
            assertThat(row.currentPrice()).isEqualByComparingTo(BigDecimal.valueOf(100 + row.rank()));
            assertThat(row.changeAmount()).isEqualByComparingTo(BigDecimal.valueOf(row.rank() - 1));
            assertThat(row.changeRatePercent()).isEqualByComparingTo(BigDecimal.valueOf(1 - row.rank()));
            assertThat(row.quoteCheckedAt()).isEqualTo(NOW);
            assertThat(row.quoteStatus()).isEqualTo(QuoteStatus.AVAILABLE);
        });
        verify(gateway).getRanking(eq(Optional.empty()), any(CollectionDeadline.class));
        verify(gateway).getQuotes(eq(codes), any(CollectionDeadline.class));
        verifyNoMoreInteractions(gateway);
    }

    @Test
    @DisplayName("재수집 실패 시 마지막 정상 목록과 시각을 60초 미만까지 보존하고 복구한다")
    void refresh_retainsLastSuccessUntilTtl_whenRankingFails() {
        // given
        when(clock.instant()).thenReturn(NOW);
        var page = new RankingPage(List.of(new Ranking("005930", "삼성전자", 1,
                BigDecimal.valueOf(70000), null, null, null)), Optional.empty());
        when(gateway.getRanking(eq(Optional.empty()), any(CollectionDeadline.class))).thenReturn(page)
                .thenThrow(new BusinessException(ErrorCode.KIWOOM_UPSTREAM_ERROR))
                .thenThrow(new BusinessException(ErrorCode.KIWOOM_RATE_LIMIT)).thenReturn(page);

        // when
        service.refresh();
        var original = service.getSnapshot();
        when(clock.instant()).thenReturn(NOW.plusSeconds(25));
        service.refresh();
        when(clock.instant()).thenReturn(NOW.plusSeconds(59));
        service.refresh();

        // then
        assertThat(service.getSnapshot().items()).isEqualTo(original.items());
        assertThat(service.getSnapshot().rankedAt()).isEqualTo(NOW);
        assertThat(service.getSnapshot().rankingStatus()).isEqualTo(RankingStatus.STALE);
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));
        assertThatThrownBy(service::getSnapshot).hasMessage(ErrorCode.POPULAR_RANKING_UNAVAILABLE.getMessage());

        service.refresh();
        assertThat(service.getSnapshot().rankingStatus()).isEqualTo(RankingStatus.FRESH);
        assertThat(service.getSnapshot().rankedAt()).isEqualTo(NOW.plusSeconds(60));
        verify(gateway, times(4)).getRanking(eq(Optional.empty()), any(CollectionDeadline.class));
    }

    @Test
    @DisplayName("정상 누락 때는 값을 비우고 다음 조회 실패 때 마지막 유효 시세를 제공한다")
    void refresh_preservesLastObservationAcrossMissing_whenQuoteRefreshFails() {
        // given
        var first = new Ranking("005930", "삼성전자", 1, null, null, null, null);
        var second = new Ranking("000660", "SK하이닉스", 2, null, null, null, null);
        var page = new RankingPage(List.of(first, second), Optional.empty());
        var priorQuote = new Quote(BigDecimal.valueOf(70000), null, BigDecimal.ZERO);
        when(gateway.getRanking(eq(Optional.empty()), any(CollectionDeadline.class))).thenReturn(page);
        when(gateway.getQuotes(eq(List.of("005930", "000660")), any(CollectionDeadline.class)))
                .thenReturn(Map.of("005930", priorQuote))
                .thenReturn(Map.of())
                .thenThrow(new BusinessException(ErrorCode.KIWOOM_UPSTREAM_ERROR));
        when(clock.instant()).thenReturn(NOW);

        // when
        service.refresh();
        var partial = service.getSnapshot().items().get(0);
        when(clock.instant()).thenReturn(NOW.plusSeconds(20));
        service.refresh();
        var missing = service.getSnapshot().items().get(0);
        when(clock.instant()).thenReturn(NOW.plusSeconds(40));
        service.refresh();
        var result = service.getSnapshot();

        // then
        assertThat(partial.quoteStatus()).isEqualTo(QuoteStatus.PARTIAL);
        assertThat(partial.changeAmount()).isNull();
        assertThat(partial.changeRatePercent()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(missing.quoteStatus()).isEqualTo(QuoteStatus.MISSING);
        assertThat(missing.currentPrice()).isNull();
        assertThat(missing.quoteCheckedAt()).isNull();
        assertThat(result.rankingStatus()).isEqualTo(RankingStatus.FRESH);
        assertThat(result.items()).satisfiesExactly(row -> {
            assertThat(row.stockCode()).isEqualTo("005930");
            assertThat(row.quoteStatus()).isEqualTo(QuoteStatus.STALE);
            assertThat(row.currentPrice()).isEqualByComparingTo("70000");
            assertThat(row.quoteCheckedAt()).isEqualTo(NOW);
        }, row -> {
            assertThat(row.stockCode()).isEqualTo("000660");
            assertThat(row.quoteStatus()).isEqualTo(QuoteStatus.UNAVAILABLE);
            assertThat(row.currentPrice()).isNull();
            assertThat(row.quoteCheckedAt()).isNull();
        });
    }

    @Test
    @DisplayName("순위에서 빠진 종목이 돌아오면 이전 시세를 재사용하지 않는다")
    void refresh_dropsQuoteWhenStockLeavesRanking() {
        var ranking = new Ranking("005930", "삼성전자", 1, null, null, null, null);
        var ranked = new RankingPage(List.of(ranking), Optional.empty());
        var empty = new RankingPage(List.of(), Optional.empty());
        var quote = new Quote(BigDecimal.valueOf(70000), BigDecimal.ZERO, BigDecimal.ZERO);
        when(gateway.getRanking(eq(Optional.empty()), any(CollectionDeadline.class)))
                .thenReturn(ranked, empty, ranked, ranked);
        when(gateway.getQuotes(eq(List.of("005930")), any(CollectionDeadline.class)))
                .thenReturn(Map.of("005930", quote))
                .thenThrow(new BusinessException(ErrorCode.KIWOOM_UPSTREAM_ERROR))
                .thenReturn(Map.of("005930", quote));
        when(clock.instant()).thenReturn(NOW);
        service.refresh();
        service.refresh();
        service.refresh();

        assertThat(service.getSnapshot().items()).singleElement().satisfies(row -> {
            assertThat(row.quoteStatus()).isEqualTo(QuoteStatus.UNAVAILABLE);
            assertThat(row.currentPrice()).isNull();
            assertThat(row.quoteCheckedAt()).isNull();
        });

        when(clock.instant()).thenReturn(NOW.plusSeconds(20));
        service.refresh();
        assertThat(service.getSnapshot().items()).singleElement().satisfies(row -> {
            assertThat(row.quoteStatus()).isEqualTo(QuoteStatus.AVAILABLE);
            assertThat(row.quoteCheckedAt()).isEqualTo(NOW.plusSeconds(20));
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("후속 페이지가 호출 한도 또는 기한에 걸리면 확인된 순위와 기존 시세를 유지한다")
    void refresh_keepsConfirmedRanking_whenContinuationIsLimitedOrLate(boolean late) {
        // given
        var stock = new Ranking("005930", "삼성전자", 1, null, null, null, null);
        var absent = new Ranking("000660", "SK하이닉스", 2, null, null, null, null);
        var added = new Ranking("035420", "NAVER", 2, null, null, null, null);
        var cursor = Optional.of("next");
        when(gateway.getRanking(eq(Optional.empty()), any(CollectionDeadline.class)))
                .thenReturn(new RankingPage(List.of(stock, absent), Optional.empty()),
                        new RankingPage(List.of(stock, added), cursor));
        when(gateway.getQuotes(eq(List.of("005930", "000660")), any(CollectionDeadline.class)))
                .thenReturn(Map.of("005930", new Quote(BigDecimal.valueOf(70000), BigDecimal.ZERO, BigDecimal.ZERO)));
        when(gateway.getRanking(eq(cursor), any(CollectionDeadline.class))).thenAnswer(call -> {
            if (!late) {
                throw new BusinessException(ErrorCode.KIWOOM_RATE_LIMIT);
            }
            var deadline = call.getArgument(1, CollectionDeadline.class);
            nanoTime.addAndGet(deadline.remainingNanos() + 1);
            return new RankingPage(List.of(absent), Optional.of("unused"));
        });
        when(clock.instant()).thenReturn(NOW);
        service.refresh();
        when(clock.instant()).thenReturn(NOW.plusSeconds(20));

        // when
        service.refresh();

        // then
        var result = service.getSnapshot();
        assertThat(result.rankedAt()).isEqualTo(NOW.plusSeconds(20));
        assertThat(result.rankingStatus()).isEqualTo(RankingStatus.STALE);
        assertThat(result.items()).satisfiesExactly(row -> {
            assertThat(row.stockCode()).isEqualTo("005930");
            assertThat(row.currentPrice()).isEqualByComparingTo("70000");
            assertThat(row.quoteCheckedAt()).isEqualTo(NOW);
            assertThat(row.quoteStatus()).isEqualTo(QuoteStatus.STALE);
        }, row -> {
            assertThat(row.stockCode()).isEqualTo("035420");
            assertThat(row.currentPrice()).isNull();
            assertThat(row.quoteCheckedAt()).isNull();
            assertThat(row.quoteStatus()).isEqualTo(QuoteStatus.UNAVAILABLE);
        });
        verify(gateway, times(2)).getRanking(eq(Optional.empty()), any(CollectionDeadline.class));
        verify(gateway).getRanking(eq(cursor), any(CollectionDeadline.class));
        verify(gateway).getQuotes(eq(List.of("005930", "000660")), any(CollectionDeadline.class));
        verifyNoMoreInteractions(gateway);
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, 0, 1})
    @DisplayName("회차 마감 직전 시세만 게시하고 마감부터는 기존 관측을 유지한다")
    void refresh_publishesOnlyTimelyQuote_whenCompletionIsNearDeadline(long offset) {
        // given
        var ranking = new Ranking("005930", "삼성전자", 1, null, null, null, null);
        var prior = new Quote(BigDecimal.valueOf(70000), BigDecimal.ZERO, BigDecimal.ZERO);
        var late = new Quote(BigDecimal.valueOf(71000), BigDecimal.ONE, BigDecimal.ONE);
        when(gateway.getRanking(eq(Optional.empty()), any(CollectionDeadline.class)))
                .thenReturn(new RankingPage(List.of(ranking), Optional.empty()));
        when(gateway.getQuotes(eq(List.of("005930")), any(CollectionDeadline.class)))
                .thenReturn(Map.of("005930", prior))
                .thenAnswer(call -> {
                    var deadline = call.getArgument(1, CollectionDeadline.class);
                    nanoTime.addAndGet(deadline.remainingNanos() + offset);
                    return Map.of("005930", late);
                });
        when(clock.instant()).thenReturn(NOW);
        service.refresh();

        when(clock.instant()).thenReturn(NOW.plusSeconds(20));

        // when
        service.refresh();

        // then
        boolean timely = offset < 0;
        var result = service.getSnapshot();
        assertThat(result.rankedAt()).isEqualTo(NOW.plusSeconds(20));
        assertThat(result.rankingStatus()).isEqualTo(RankingStatus.FRESH);
        assertThat(result.items()).singleElement().satisfies(row -> {
            assertThat(row.currentPrice()).isEqualByComparingTo(timely ? "71000" : "70000");
            assertThat(row.quoteCheckedAt()).isEqualTo(timely ? NOW.plusSeconds(20) : NOW);
            assertThat(row.quoteStatus()).isEqualTo(timely ? QuoteStatus.AVAILABLE : QuoteStatus.STALE);
        });
    }

    @Test
    @DisplayName("응답 읽기 시간이 초과되면 같은 페이지를 한 번 다시 요청한다")
    void refresh_retriesSamePage_whenReadTimesOutWithBudgetRemaining() {
        // given
        when(clock.instant()).thenReturn(NOW);
        var next = Optional.of("next");
        when(gateway.getRanking(eq(Optional.empty()), any(CollectionDeadline.class))).thenReturn(new RankingPage(List.of(), next));
        when(gateway.getRanking(eq(next), any(CollectionDeadline.class))).thenAnswer(call -> {
            nanoTime.set(5_000_000_000L);
            throw new RankingReadTimeout();
        }).thenReturn(new RankingPage(List.of(), Optional.empty()));

        // when
        service.refresh();

        // then
        assertThat(service.getSnapshot().rankingStatus()).isEqualTo(RankingStatus.FRESH);
        verify(gateway, times(2)).getRanking(eq(next), any(CollectionDeadline.class));
    }

    @Test
    @DisplayName("이미 재시도했다면 다음 페이지의 읽기 시간 초과를 재시도하지 않는다")
    void refresh_doesNotRetryAnotherPage_whenRetryAlreadyUsed() {
        // given
        var next = Optional.of("next");
        when(gateway.getRanking(eq(Optional.empty()), any(CollectionDeadline.class))).thenThrow(new RankingReadTimeout())
                .thenReturn(new RankingPage(List.of(), next));
        when(gateway.getRanking(eq(next), any(CollectionDeadline.class))).thenThrow(new RankingReadTimeout());

        // when
        service.refresh();

        // then
        assertThatThrownBy(service::getSnapshot).hasMessage(ErrorCode.POPULAR_RANKING_UNAVAILABLE.getMessage());
        verify(gateway, times(2)).getRanking(eq(Optional.empty()), any(CollectionDeadline.class));
        verify(gateway).getRanking(eq(next), any(CollectionDeadline.class));
    }

    @Test
    @DisplayName("첫 수집이 끝나기 전에는 준비 중이며 예산이 부족한 시간 초과는 재시도하지 않는다")
    void refresh_doesNotRetry_whenRemainingBudgetIsTooShort() {
        // given
        assertThatThrownBy(service::getSnapshot).hasMessage(ErrorCode.POPULAR_RANKING_NOT_READY.getMessage());
        when(gateway.getRanking(eq(Optional.empty()), any(CollectionDeadline.class))).thenAnswer(call -> {
            nanoTime.set(10_000_000_000L);
            throw new RankingReadTimeout();
        });

        // when
        service.refresh();

        // then
        verify(gateway).getRanking(eq(Optional.empty()), any(CollectionDeadline.class));
        assertThatThrownBy(service::getSnapshot).hasMessage(ErrorCode.POPULAR_RANKING_UNAVAILABLE.getMessage());
    }

    @Test
    @DisplayName("회차 기한이 지나면 다음 순위 페이지를 요청하지 않는다")
    void refresh_stopsPagination_whenCollectionBudgetExpires() {
        // given
        when(clock.instant()).thenReturn(NOW);
        when(gateway.getRanking(eq(Optional.empty()), any(CollectionDeadline.class))).thenAnswer(call -> {
            nanoTime.set(15_000_000_000L);
            return new RankingPage(List.of(), Optional.of("next"));
        });

        // when
        service.refresh();

        // then
        verify(gateway).getRanking(eq(Optional.empty()), any(CollectionDeadline.class));
        verifyNoMoreInteractions(gateway);
        assertThatThrownBy(service::getSnapshot).hasMessage(ErrorCode.POPULAR_RANKING_UNAVAILABLE.getMessage());
    }

    @Test
    void unexpectedFailureLogOmitsRawSupplierMessage() {
        when(clock.instant()).thenReturn(NOW);
        when(gateway.getRanking(eq(Optional.empty()), any(CollectionDeadline.class)))
                .thenThrow(new IllegalStateException("unique-placeholder-secret"));
        var logger = (Logger) LoggerFactory.getLogger(PopularStockSnapshotService.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            service.refresh();
            assertThat(appender.list).filteredOn(event -> event.getFormattedMessage().contains("stage=unexpected"))
                    .hasSize(1);
            assertThat(appender.list).allSatisfy(event -> {
                assertThat(event.getFormattedMessage()).doesNotContain("unique-placeholder-secret");
                assertThat(event.getThrowableProxy()).isNull();
            });
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void expiresCompletedRankingAndRejectsRepeatedPaginationKey() {
        when(clock.instant()).thenReturn(NOW);
        var next = Optional.of("next");
        when(gateway.getRanking(eq(Optional.empty()), any(CollectionDeadline.class)))
                .thenReturn(new RankingPage(List.of(), Optional.empty()), new RankingPage(List.of(), next));
        when(gateway.getRanking(eq(next), any(CollectionDeadline.class))).thenReturn(new RankingPage(List.of(), next));
        service.refresh();
        assertThat(service.getSnapshot().items()).isEmpty();

        when(clock.instant()).thenReturn(NOW.plusSeconds(60));
        assertThatThrownBy(service::getSnapshot).hasMessage(ErrorCode.POPULAR_RANKING_UNAVAILABLE.getMessage());
        service.refresh();
        verify(gateway).getRanking(eq(next), any(CollectionDeadline.class));
        assertThatThrownBy(service::getSnapshot).hasMessage(ErrorCode.POPULAR_RANKING_UNAVAILABLE.getMessage());
    }
}
