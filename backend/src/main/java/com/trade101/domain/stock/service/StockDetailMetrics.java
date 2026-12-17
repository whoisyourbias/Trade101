package com.trade101.domain.stock.service;

import com.trade101.global.observability.StockChartTrace;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
public class StockDetailMetrics {
    private final ObjectProvider<MeterRegistry> meters;

    public StockDetailMetrics(ObjectProvider<MeterRegistry> meters) {
        this.meters = meters;
    }

    void count(String event) {
        var registry = meters.getIfAvailable();
        if (registry != null) {
            registry.counter("stock.detail.events", "event", event).increment();
        }
    }

    public void phase(String phase, long startedAt) {
        StockChartTrace.phase(phase, startedAt);
        var registry = meters.getIfAvailable();
        if (registry != null) {
            registry.timer("stock.detail.phase", "phase", phase)
                    .record(System.nanoTime() - startedAt, TimeUnit.NANOSECONDS);
        }
    }

    void snapshot(String area, long startedAt) {
        var registry = meters.getIfAvailable();
        if (registry != null) {
            registry.timer("stock.detail.snapshot", "area", area)
                    .record(System.nanoTime() - startedAt, TimeUnit.NANOSECONDS);
        }
    }
}
