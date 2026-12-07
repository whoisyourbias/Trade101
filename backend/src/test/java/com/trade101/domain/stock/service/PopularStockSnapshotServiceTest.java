package com.trade101.domain.stock.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.trade101.domain.stock.gateway.PopularStockGateway;
import com.trade101.domain.stock.gateway.PopularStockGateway.Ranking;
import com.trade101.domain.stock.gateway.PopularStockGateway.RankingPage;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class PopularStockSnapshotServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-06T01:00:00Z");
    private final PopularStockGateway gateway = mock(PopularStockGateway.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final Clock clock = mock(Clock.class);
    private final AtomicLong nanoTime = new AtomicLong();
    private final PopularStockSnapshotService service = new PopularStockSnapshotService(
            gateway, meters, clock, nanoTime::get);

    @AfterEach
    void closeResources() {
        service.stop();
        meters.close();
    }

    @Test
    @DisplayName("순위 응답의 상위 20종목과 종목별 가격을 추가 호출 없이 제공한다")
    void refresh_publishesSortedTopTwenty_whenRankingHasMoreThanTwenty() {
        // given
        when(clock.instant()).thenReturn(NOW);
        var ranking = IntStream.iterate(21, rank -> rank - 1).limit(21)
                .mapToObj(rank -> new Ranking("%06d".formatted(rank), "종목 " + rank, rank, BigDecimal.valueOf(rank),
                        BigDecimal.ZERO, null, LocalDateTime.parse("2026-12-06T10:00:00"))).toList();
        when(gateway.getRanking(Optional.empty())).thenReturn(new RankingPage(ranking, Optional.empty()));

        // when
        service.refresh();

        // then
        var expectedRanks = IntStream.rangeClosed(1, 20).boxed().toList();
        assertThat(service.getSnapshot().items()).extracting(row -> row.rank()).containsExactlyElementsOf(expectedRanks);
        assertThat(service.getSnapshot().items()).extracting(row -> row.referencePrice())
                .containsExactlyElementsOf(expectedRanks.stream().map(BigDecimal::valueOf).toList());
        verify(gateway).getRanking(Optional.empty());
        verifyNoMoreInteractions(gateway);
    }

    @Test
    @DisplayName("순위가 실패하면 이전 목록을 숨기고 성공한 다음 회차의 목록을 제공한다")
    void refresh_recoversPublicRanking_whenNextCollectionSucceeds() {
        // given
        when(clock.instant()).thenReturn(NOW);
        var page = new RankingPage(List.of(new Ranking("005930", "삼성전자", 1,
                BigDecimal.valueOf(70000), null, null, null)), Optional.empty());
        when(gateway.getRanking(Optional.empty())).thenReturn(page)
                .thenThrow(new BusinessException(ErrorCode.KIWOOM_UPSTREAM_ERROR)).thenReturn(page);

        // when
        service.refresh();
        service.refresh();

        // then
        assertThatThrownBy(service::getSnapshot).hasMessage(ErrorCode.POPULAR_RANKING_UNAVAILABLE.getMessage());
        service.refresh();
        assertThat(service.getSnapshot().items()).singleElement().satisfies(row ->
                assertThat(row.referencePrice()).isEqualByComparingTo("70000"));
    }

    @Test
    @DisplayName("회차 기한이 지나면 다음 순위 페이지를 요청하지 않는다")
    void refresh_stopsPagination_whenCollectionBudgetExpires() {
        // given
        when(clock.instant()).thenReturn(NOW);
        when(gateway.getRanking(Optional.empty())).thenAnswer(call -> {
            nanoTime.set(15_000_000_000L);
            return new RankingPage(List.of(), Optional.of("next"));
        });

        // when
        service.refresh();

        // then
        verify(gateway).getRanking(Optional.empty());
        verifyNoMoreInteractions(gateway);
        assertThatThrownBy(service::getSnapshot).hasMessage(ErrorCode.POPULAR_RANKING_UNAVAILABLE.getMessage());
    }

    @Test
    void unexpectedFailureLogOmitsRawSupplierMessage() {
        when(clock.instant()).thenReturn(NOW);
        when(gateway.getRanking(Optional.empty()))
                .thenThrow(new IllegalStateException("unique-placeholder-secret"));
        var logger = (Logger) LoggerFactory.getLogger(PopularStockSnapshotService.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            service.refresh();
            assertThat(appender.list).singleElement().satisfies(event -> {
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
        when(gateway.getRanking(Optional.empty()))
                .thenReturn(new RankingPage(List.of(), Optional.empty()), new RankingPage(List.of(), next));
        when(gateway.getRanking(next)).thenReturn(new RankingPage(List.of(), next));
        service.refresh();
        assertThat(service.getSnapshot().items()).isEmpty();

        when(clock.instant()).thenReturn(NOW.plusSeconds(60));
        assertThatThrownBy(service::getSnapshot).hasMessage(ErrorCode.POPULAR_RANKING_UNAVAILABLE.getMessage());
        service.refresh();
        verify(gateway).getRanking(next);
        assertThatThrownBy(service::getSnapshot).hasMessage(ErrorCode.POPULAR_RANKING_UNAVAILABLE.getMessage());
    }
}
