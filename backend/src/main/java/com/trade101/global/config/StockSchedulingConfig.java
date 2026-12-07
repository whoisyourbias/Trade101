package com.trade101.global.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
class StockSchedulingConfig {

    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler popularStockTaskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("popular-stock-snapshot-");
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }
}
