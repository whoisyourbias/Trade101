package com.trade101.domain.stock.service;

import com.trade101.domain.stock.dto.StockSearchResponse;
import com.trade101.domain.stock.service.StockMasterCollector.CollectionResult;
import com.trade101.domain.stock.service.StockSearchCatalog.Entry;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Service;

/**
 * 서버 메모리에 보관한 종목 목록으로 검색한다. 검색 요청은 키움을 호출하지 않는다.
 * 목록은 시작 직후와 매일 07:30(한국 시간)에 다시 받고, 실패하면 기존 목록을 유지한 채 5분 뒤 다시 시도한다.
 */
@Service
public class StockSearchService {
    private static final Logger LOG = LoggerFactory.getLogger(StockSearchService.class);
    static final String DAILY_REFRESH_CRON = "0 30 7 * * *";
    static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Seoul");
    static final Duration RETRY_DELAY = Duration.ofMinutes(5);

    private final StockMasterCollector stockMasterCollector;
    private final TaskScheduler stockSearchTaskScheduler;
    private final Clock clock;

    private volatile StockSearchCatalog catalog;
    private boolean started;
    private ScheduledFuture<?> dailyRefreshTask;
    private ScheduledFuture<?> retryTask;
    private Instant retryAt;

    @Autowired
    public StockSearchService(StockMasterCollector stockMasterCollector,
                              @Qualifier("stockSearchTaskScheduler") TaskScheduler stockSearchTaskScheduler) {
        this(stockMasterCollector, stockSearchTaskScheduler, Clock.systemUTC());
    }

    StockSearchService(StockMasterCollector stockMasterCollector, TaskScheduler stockSearchTaskScheduler, Clock clock) {
        this.stockMasterCollector = stockMasterCollector;
        this.stockSearchTaskScheduler = stockSearchTaskScheduler;
        this.clock = clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void start() {
        if (started) {
            return;
        }
        started = true;
        stockSearchTaskScheduler.schedule(this::refresh, clock.instant());
        dailyRefreshTask = stockSearchTaskScheduler.schedule(this::refresh,
                new CronTrigger(DAILY_REFRESH_CRON, MARKET_ZONE));
    }

    @PreDestroy
    public synchronized void stop() {
        if (dailyRefreshTask != null) {
            dailyRefreshTask.cancel(true);
        }
        cancelRetry();
    }

    public StockSearchResponse search(String query) {
        validateQuery(query);

        StockSearchCatalog currentCatalog = catalog;
        if (currentCatalog == null) {
            throw new BusinessException(ErrorCode.STOCK_SEARCH_NOT_READY);
        }

        List<StockSearchResponse.Item> items = currentCatalog.search(query).stream()
                .map(StockSearchService::toItem)
                .toList();
        return new StockSearchResponse(items);
    }

    // 스케줄러 스레드가 하나라 수집은 동시에 두 번 실행되지 않는다.
    void refresh() {
        Instant startedAt = clock.instant();
        try {
            CollectionResult result = stockMasterCollector.collect(startedAt);
            catalog = result.catalog();
            cancelRetry();
            LOG.info("Stock search catalog loaded stocks={} byMarket={} elapsedMs={}", result.catalog().size(),
                    result.stockCountByMarket(), Duration.between(startedAt, clock.instant()).toMillis());
        } catch (RuntimeException failure) {
            // 예외가 스케줄러 밖으로 나가면 매일 갱신 일정이 멈추므로 모두 잡아 기존 목록을 유지한다.
            Instant nextRetryAt = scheduleRetry();
            LOG.warn("Stock search catalog load failed cause={} keptCatalog={} retryAt={}",
                    failure.getClass().getSimpleName(), catalog != null, nextRetryAt);
        }
    }

    void replaceCatalog(StockSearchCatalog newCatalog) {
        catalog = newCatalog;
    }

    /** 대기 중인 재시도가 있으면 새로 예약하지 않고 그 예정 시각을 돌려준다. */
    private synchronized Instant scheduleRetry() {
        if (retryTask != null) {
            return retryAt;
        }
        retryAt = clock.instant().plus(RETRY_DELAY);
        retryTask = stockSearchTaskScheduler.schedule(this::runRetry, retryAt);
        return retryAt;
    }

    private void runRetry() {
        clearRetry();
        refresh();
    }

    // 실행 중인 재시도 자신이 "대기 중"으로 남으면 실패 시 다음 재시도를 예약하지 못하므로 먼저 비운다.
    private synchronized void clearRetry() {
        retryTask = null;
        retryAt = null;
    }

    private synchronized void cancelRetry() {
        if (retryTask != null) {
            retryTask.cancel(false);
            retryTask = null;
            retryAt = null;
        }
    }

    private static void validateQuery(String query) {
        if (query == null || query.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }

    private static StockSearchResponse.Item toItem(Entry entry) {
        return new StockSearchResponse.Item(entry.stockCode(), entry.stockName(), entry.market().name());
    }
}
