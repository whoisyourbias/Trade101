package com.trade101.global.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration(proxyBeanMethods = false)
class StockSchedulingConfig {

    @Bean(defaultCandidate = false)
    ThreadPoolTaskExecutor stockDetailExecutor() {
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(8);
        executor.setQueueCapacity(64);
        executor.setThreadNamePrefix("stock-detail-");
        return executor;
    }

    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler stockChartMaintenanceScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2);
        scheduler.setThreadNamePrefix("stock-chart-maintenance-");
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }

    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler stockChartCollectionScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("stock-chart-collection-");
        return scheduler;
    }

    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler popularStockTaskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("popular-stock-snapshot-");
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }

    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler stockSearchTaskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("stock-search-");
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }
}
