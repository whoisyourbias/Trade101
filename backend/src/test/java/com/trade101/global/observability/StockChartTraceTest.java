package com.trade101.global.observability;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class StockChartTraceTest {
    @Test
    @DisplayName("보충 결과에는 요청이나 작업 추적 ID 및 목표 구간을 기록한다")
    void result_includesOutcomeAndTarget_whenChartTraceExists() {
        // given
        var logger = (Logger) LoggerFactory.getLogger(StockChartTrace.class);
        var old = logger.getLevel();
        var out = new ListAppender<ILoggingEvent>();
        out.start();
        logger.addAppender(out);
        logger.setLevel(Level.DEBUG);
        var from = Instant.parse("2026-12-16T00:00:00Z");
        try {
            // when
            StockChartTrace.result("public_refill", "005930", "SECOND", from, from.plusSeconds(1), "continued");
            try (var trace = StockChartTrace.open("chart-refill-example")) {
                StockChartTrace.result("public_refill", "005930", "SECOND", from, from.plusSeconds(1), "continued");
            }

            // then
            assertThat(out.list).singleElement().satisfies(event ->
                    assertThat(event.getFormattedMessage()).contains("traceId=chart-refill-example",
                            "symbol=005930", "interval=SECOND", "from=" + from, "outcome=continued"));
        } finally {
            logger.detachAppender(out);
            logger.setLevel(old);
        }
    }
}
