package com.trade101.domain.stock.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest;
import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.domain.stock.entity.StockChartSeries;
import com.trade101.domain.stock.gateway.StockChartCollectionEvents;
import com.trade101.domain.stock.gateway.StockChartGateway;
import com.trade101.domain.stock.gateway.StockTradeReceived;
import com.trade101.domain.stock.repository.StockChartHistoryRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

public final class IntradayHistoryFixture {
    static final String SYMBOL = "005930";
    static final Instant OPEN = Instant.parse("2026-12-16T00:00:00Z");

    private IntradayHistoryFixture() {
    }

    static StockTradeReceived trade(Instant time, long price, long quantity, long cumulative) {
        return new StockTradeReceived(SYMBOL, SYMBOL, StockTradeReceived.Exchange.KRX,
                time.atZone(KrxTradingCalendar.KST).toLocalTime(), BigDecimal.valueOf(price),
                StockTradeReceived.PriceMovement.FLAT, null, null, quantity, null, cumulative);
    }

    public static List<com.trade101.domain.stock.entity.StockChartBar> replayPublicCollection(
            String symbol, List<StockChartCollectionEvents.Trade> trades, Instant from, Instant through) throws Exception {
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(source).load().migrate();
            var beans = new DefaultListableBeanFactory();
            beans.registerSingleton("jdbcTemplate", new JdbcTemplate(source));
            var repository = beans.createBean(StockChartHistoryRepository.class);
            var chartClock = Clock.fixed(through, ZoneOffset.UTC);
            var calendar = new KrxTradingCalendar(new JsonMapper());
            var collector = new StockChartCollectionService(repository, calendar, chartClock, "mock", true);
            var first = trades.get(0);
            collector.subscription(new StockChartCollectionEvents.Subscription(first.epoch(), Set.of(symbol),
                    Set.of(symbol), first.receivedAt()));
            for (var event : trades) {
                collector.trade(event);
                collector.drain();
            }
            var gateway = mock(StockChartGateway.class);
            var selections = mock(StockDetailSelectionService.class);
            when(selections.selected(any())).thenReturn(true);
            when(selections.current(any())).thenReturn(true);
            var history = new DefaultListableBeanFactory();
            history.registerSingleton("stockChartHistoryService",
                    new StockChartHistoryService(repository, gateway, calendar, chartClock, "mock"));
            var chart = new StockDetailChartService(selections, gateway, calendar, new StockDetailChartPublisher(selections),
                    Runnable::run, chartClock, mock(StockDetailMetrics.class),
                    history.getBeanProvider(StockChartHistoryService.class));
            var sync = mock(StockDetailSelectionService.Sync.class);
            when(sync.memberId()).thenReturn(1L);
            when(sync.version()).thenReturn(1L);
            when(sync.request()).thenReturn(new StockDetailSelectionRequest(UUID.randomUUID(), 1, symbol, Interval.SECOND, 1));
            chart.begin(sync);
            verify(selections, atLeastOnce()).send(eq(sync), eq("stock-detail-chart-complete"), any(), any());
            verifyNoInteractions(gateway);
            return repository.window(StockChartSeries.domestic("mock", symbol, Interval.SECOND, null), from, through, 4096)
                    .rows();
        }
    }
}
