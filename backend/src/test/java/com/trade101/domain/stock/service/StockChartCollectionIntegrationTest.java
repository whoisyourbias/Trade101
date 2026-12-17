package com.trade101.domain.stock.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.domain.stock.entity.StockChartBar;
import com.trade101.domain.stock.entity.StockChartCoverage;
import com.trade101.domain.stock.entity.StockChartSeries;
import com.trade101.domain.stock.gateway.StockChartCollectionEvents;
import com.trade101.domain.stock.repository.StockChartHistoryRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

class StockChartCollectionIntegrationTest {
    @Test
    @DisplayName("기존 이력을 보존한 채 승인된 완전한 초를 적재하고 만료 임대의 늦은 응답을 막는다")
    void collect_preservesExistingDataAndRejectsStaleLease_whenWorkerIsReplaced() throws Exception {
        // given
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(source).target("7").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO stock_chart_series
                        (source_environment,market,stock_code,interval_code,adjustment_mode,basis_date_key)
                    VALUES ('mock','KRX','005930','SECOND','1',0)
                    """);
            jdbc.update("""
                    INSERT INTO stock_chart_generations (series_id,generation,state,created_at)
                    SELECT id,1,'ACTIVE','2026-12-15 01:00:00' FROM stock_chart_series
                    """);
            jdbc.update("""
                    INSERT INTO stock_chart_bars
                    SELECT id,1,'2026-12-15 01:00:00',99,99,99,99,1,'2026-12-15 01:00:01'
                    FROM stock_chart_series
                    """);
            Flyway.configure().dataSource(source).load().migrate();
            var beans = new DefaultListableBeanFactory();
            beans.registerSingleton("jdbcTemplate", jdbc);
            var repository = beansProvider(beans);
            var open = IntradayHistoryFixture.OPEN;
            var symbol = IntradayHistoryFixture.SYMBOL;
            var series = StockChartSeries.domestic("mock", symbol, Interval.SECOND, null);
            var now = Clock.fixed(open.plusSeconds(5), ZoneOffset.UTC);
            var collection = new StockChartCollectionService(repository, new KrxTradingCalendar(new JsonMapper()),
                    now, "mock", true);
            var epoch = UUID.randomUUID();

            // when
            collection.subscription(new StockChartCollectionEvents.Subscription(epoch, Set.of(symbol), Set.of(symbol), open));
            push(collection, epoch, open, 100, 1, 1);
            push(collection, epoch, open.plusSeconds(1), 101, 2, 3);
            push(collection, epoch, open.plusSeconds(1), 102, 3, 6);
            push(collection, epoch, open.plusSeconds(1), 102, 3, 6);
            push(collection, epoch, open.plusSeconds(2), 103, 1, 7);
            collection.drain();
            var a = repository.claimCollectionGap("mock", open.plusSeconds(5), open);
            var replacementTime = open.plusSeconds(36);
            var b = repository.claimCollectionGap("mock", replacementTime, open);
            var disputed = new StockChartCoverage(open, open.plusSeconds(1), StockChartCoverage.Kind.NO_TRADE, replacementTime);
            var replacementClock = Clock.fixed(replacementTime, ZoneOffset.UTC);

            // then
            var legacy = repository.window(series, open.minusSeconds(86400), open, 1);
            assertThat(legacy.rows()).singleElement().satisfies(row -> {
                assertThat(row.close()).isEqualByComparingTo(BigDecimal.valueOf(99));
                assertThat(row.source()).isEqualTo(StockChartBar.Source.REST);
            });
            assertThat(repository.window(series, open, open.plusSeconds(3), 10).rows()).singleElement().satisfies(row -> {
                assertThat(row.start()).isEqualTo(open.plusSeconds(1));
                assertThat(row.volume()).isEqualTo(5);
                assertThat(row.close()).isEqualByComparingTo(BigDecimal.valueOf(102));
                assertThat(row.source()).isEqualTo(StockChartBar.Source.LIVE);
            });
            assertThat(b.id()).isEqualTo(a.id());
            assertThat(b.token()).isNotEqualTo(a.token());
            assertThat(repository.storeCollectionGap(a, List.of(), disputed, open, replacementClock, Duration.ZERO))
                    .isFalse();
            assertThat(repository.window(series, open, open.plusSeconds(1), 1).coverage()).isEmpty();
            assertThat(repository.storeCollectionGap(b, List.of(), disputed, open, replacementClock, Duration.ZERO))
                    .isTrue();
            assertThat(repository.window(series, open, open.plusSeconds(1), 1).coverage())
                    .singleElement().extracting(StockChartCoverage::kind).isEqualTo(StockChartCoverage.Kind.NO_TRADE);
        }
    }

    @Test
    @DisplayName("장중 백그라운드 호출은 대기 중인 사용자 요청에 다음 기회를 양보한다")
    void backgroundPage_yieldsNextAdmission_whenForegroundIsPending() {
        // given
        var admission = new StockChartRequestPriority();

        // when
        try (var background = admission.backgroundPage(true); var user = admission.userRequest()) {
            // then
            assertThat(background).isNotNull();
            assertThat(admission.backgroundPage(true)).isNull();
            background.close();
            assertThat(admission.backgroundPage(true)).isNull();
            try (var afterClose = admission.backgroundPage(false)) {
                assertThat(afterClose).isNotNull();
            }
        }
        try (var next = admission.backgroundPage(true)) {
            assertThat(next).isNotNull();
        }
    }

    @Test
    @DisplayName("분봉과 시간봉은 날짜가 달라도 검증된 이력을 공유하고 가격 근거 없는 범위는 보류한다")
    void saveSharedIntraday_holdsUnprovenRange_whenProviderBasisChanges() {
        // given
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(source).load().migrate();
            var jdbc = new JdbcTemplate(source);
            var beans = new DefaultListableBeanFactory();
            beans.registerSingleton("jdbcTemplate", jdbc);
            var repository = beansProvider(beans);
            var open = IntradayHistoryFixture.OPEN;
            var oldDate = java.time.LocalDate.of(2026, 12, 16);
            var cutoff = open.minus(Duration.ofDays(10));
            for (var interval : List.of(Interval.MINUTE, Interval.HOUR)) {
                var dated = StockChartSeries.domestic("mock", IntradayHistoryFixture.SYMBOL, interval, oldDate);
                var shared = dated.sharedIntraday();
                var later = StockChartSeries.domestic("mock", IntradayHistoryFixture.SYMBOL, interval, oldDate.plusDays(1));
                var first = bar(open, 100);
                var second = bar(open.plusSeconds(3600), 105);
                var oldSpan = span(open, second.start().plusSeconds(1));
                repository.save(dated, List.of(first, second), oldSpan);
                repository.seedSharedIntraday(shared, cutoff, open.plus(Duration.ofDays(1)));

                // when
                var third = bar(open.plus(Duration.ofDays(1)), 106);
                var rejected = repository.saveSharedIntraday(shared, later, List.of(third),
                        span(third.start(), third.start().plusSeconds(1)), 1, cutoff, third.start().plusSeconds(2), false);
                var accepted = repository.saveSharedIntraday(shared, later, List.of(first, second, third),
                        span(open, third.start().plusSeconds(1)), 1, cutoff, third.start().plusSeconds(2), false);
                var laterAgain = StockChartSeries.domestic("mock", IntradayHistoryFixture.SYMBOL, interval, oldDate.plusDays(2));
                var corrected = List.of(bar(open, 50), bar(second.start(), 52), bar(third.start(), 53));
                var replaced = repository.saveSharedIntraday(shared, laterAgain, corrected,
                        span(open, third.start().plusSeconds(2)), 1, cutoff, third.start().plusSeconds(3), true);

                // then
                assertThat(rejected).isEqualTo(StockChartHistoryRepository.SharedWrite.HELD);
                assertThat(accepted).isEqualTo(StockChartHistoryRepository.SharedWrite.ACCEPTED);
                assertThat(replaced).isEqualTo(StockChartHistoryRepository.SharedWrite.REPLACED);
                assertThat(repository.window(shared, open, third.start().plusSeconds(2), 4).rows())
                        .containsExactly(corrected.get(2), corrected.get(1), corrected.get(0));
                assertThat(repository.window(dated, open, third.start(), 4).rows()).containsExactly(second, first);
            }
        }
    }

    private static StockChartBar bar(Instant time, long value) {
        var price = BigDecimal.valueOf(value);
        return new StockChartBar(time, price, price, price, price, 2, time.plusSeconds(1));
    }

    private static StockChartCoverage span(Instant from, Instant through) {
        return new StockChartCoverage(from, through, StockChartCoverage.Kind.COMPLETE, through);
    }

    private static StockChartHistoryRepository beansProvider(DefaultListableBeanFactory beans) {
        beans.registerBeanDefinition("stockChartHistoryRepository",
                new org.springframework.beans.factory.support.RootBeanDefinition(StockChartHistoryRepository.class,
                        org.springframework.beans.factory.support.AbstractBeanDefinition.AUTOWIRE_CONSTRUCTOR, true));
        return beans.getBean(StockChartHistoryRepository.class);
    }

    private static void push(StockChartCollectionService collection, UUID epoch, Instant at, long price,
            long quantity, long cumulative) {
        collection.trade(new StockChartCollectionEvents.Trade(epoch,
                IntradayHistoryFixture.trade(at, price, quantity, cumulative), at));
    }
}
