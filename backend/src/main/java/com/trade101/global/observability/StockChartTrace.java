package com.trade101.global.observability;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

public final class StockChartTrace {
    private static final Logger log = LoggerFactory.getLogger(StockChartTrace.class);
    private static final String MDC_KEY = "collectionId";
    private static final String PREFIX = "chart-";

    private StockChartTrace() {}

    public static String current() {
        var id = MDC.get(MDC_KEY);
        return id != null && id.startsWith(PREFIX) ? id : null;
    }

    public static Scope open(String traceId) {
        if (traceId == null) {
            return () -> {};
        }
        var previous = MDC.get(MDC_KEY);
        MDC.put(MDC_KEY, traceId);
        return () -> {
            if (previous == null) {
                MDC.remove(MDC_KEY);
            } else {
                MDC.put(MDC_KEY, previous);
            }
        };
    }

    public static void phase(String phase, long startedAt) {
        duration(current(), phase, System.nanoTime() - startedAt);
    }

    public static void duration(String traceId, String phase, long elapsedNanos) {
        if (traceId != null) {
            log.debug("stock_chart_phase traceId={} phase={} elapsedNanos={}", traceId, phase, elapsedNanos);
        }
    }

    public static void result(String operation, String symbol, String interval, java.time.Instant from,
            java.time.Instant through, String outcome) {
        var traceId = current();
        if (traceId != null) {
            log.debug("stock_chart_result traceId={} operation={} symbol={} interval={} from={} through={} outcome={}",
                    traceId, operation, symbol, interval, from, through, outcome);
        }
    }

    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }
}
