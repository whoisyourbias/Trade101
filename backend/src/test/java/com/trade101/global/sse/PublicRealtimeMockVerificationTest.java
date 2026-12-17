package com.trade101.global.sse;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi;
import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.domain.stock.gateway.StockChartCollectionEvents;
import com.trade101.domain.stock.gateway.StockTradeReceived;
import com.trade101.domain.stock.service.KrxTradingCalendar;
import com.trade101.domain.stock.service.IntradayHistoryFixture;
import com.trade101.global.time.CollectionDeadline;
import com.trade101.infra.kiwoom.api.stock.KiwoomStockChartApi;
import com.trade101.infra.kiwoom.client.KiwoomRestClient;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.springframework.context.event.EventListener;
import tools.jackson.databind.json.JsonMapper;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import org.springframework.context.annotation.Bean;
import com.trade101.infra.kiwoom.auth.KiwoomTokenProvider;
import com.trade101.infra.kiwoom.client.KiwoomRateLimiter;
import com.trade101.infra.kiwoom.config.KiwoomConfig;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import com.trade101.infra.kiwoom.websocket.KiwoomRealtimeClientFactory;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "TRADE101_46_MOCK_VERIFY", matches = "1")
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(classes = {SseHttpTestSupport.App.class, PublicRealtimeMockVerificationTest.BrokerApp.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "trade101.kiwoom.base-url=https://mockapi.kiwoom.com",
            "trade101.kiwoom.websocket-url=wss://mockapi.kiwoom.com:10000/api/websocket"
        })
class PublicRealtimeMockVerificationTest extends SseHttpTestSupport {
    @Autowired KiwoomProperties properties;
    @Autowired KiwoomStockChartApi chartApi;
    @Autowired KiwoomCredentialProvider credentialProvider;
    @Autowired ParityTrades parityTrades;

    @Test
    @DisplayName("같은 실제 모의 키움 연결에서 공개 SSE 두 곳으로 설정 종목을 전달한다")
    void publicSse_deliversMockStock_twoAnonymousStreams(CapturedOutput output) throws Exception {
        // given
        assertEquals(1, properties.getRealtimePublicSymbols().size());
        String symbol = properties.getRealtimePublicSymbols().get(0);

        // when
        try (var first = connect(request("/api/sse/public")); var second = connect(request("/api/sse/public"))) {
            assertEquals(200, first.response.statusCode());
            assertEquals(200, second.response.statusCode());
            var firstEvent = first.event(Duration.ofSeconds(55));
            var secondEvent = second.event(Duration.ofSeconds(5));

            // then
            assertEquals("stock-trade", firstEvent.name());
            assertEquals("stock-trade", secondEvent.name());
            assertEquals(symbol, firstEvent.data().path("stockCode").asText());
            assertEquals(symbol, secondEvent.data().path("stockCode").asText());
            assertEquals(1, output.getAll().lines().filter(line -> line.contains("공용 키움 실시간 연결 준비")).count());
        }
    }

    @Test
    @DisplayName("같은 정규장 초의 공용 체결과 수정주가 REST 이력을 대조한다")
    void publicChart_comparesStoredSeconds_withMockRest() throws Exception {
        // given
        var output = Path.of(System.getenv("TRADE101_INTRADAY_PARITY_DIR")).resolve("live-parity.json");
        var result = new LinkedHashMap<String, Object>();
        result.put("status", "UNVERIFIED");
        result.put("runId", UUID.randomUUID().toString());
        result.put("environment", "mock");
        var symbol = properties.getRealtimePublicSymbols().get(0);
        result.put("symbol", symbol);
        var live = new TreeMap<LocalDateTime, Candle>();
        var captured = new java.util.ArrayList<StockChartCollectionEvents.Trade>();
        var ordered = DateTimeFormatter.ofPattern("uuuuMMddHHmmss");
        try {
            // when
            var started = Instant.now();
            var clockDay = started.atZone(KrxTradingCalendar.KST).toLocalDate();
            var time = started.atZone(KrxTradingCalendar.KST).toLocalTime();
            assertTrue(!time.isBefore(java.time.LocalTime.of(9, 0)) && time.isBefore(java.time.LocalTime.of(15, 30)),
                    "Regular session is required for the live comparison");
            UUID epoch = null;
            long cumulative = -1;
            int events = 0;
            while (Instant.now().isBefore(started.plusSeconds(45))) {
                var event = parityTrades.queue.poll(1, TimeUnit.SECONDS);
                if (event == null || event.receivedAt().isBefore(started)
                        || !symbol.equals(event.trade().subscriptionCode())
                        || event.trade().exchange() != StockTradeReceived.Exchange.KRX) {
                    continue;
                }
                var trade = event.trade();
                if (trade.tradeTime() == null || trade.currentPrice() == null || trade.tradeQuantity() == null
                        || trade.cumulativeVolume() == null || trade.tradeQuantity() <= 0) {
                    live.clear();
                    captured.clear();
                    cumulative = -1;
                    events = 0;
                    continue;
                }
                if (!event.epoch().equals(epoch)
                        || cumulative >= 0 && trade.cumulativeVolume() - cumulative != trade.tradeQuantity()) {
                    live.clear();
                    captured.clear();
                    events = 0;
                }
                captured.add(event);
                epoch = event.epoch();
                cumulative = trade.cumulativeVolume();
                var at = clockDay.atTime(trade.tradeTime());
                live.merge(at, Candle.trade(trade.currentPrice(), trade.tradeQuantity()), Candle::append);
                if (++events >= 1200 && live.size() > 2) {
                    break;
                }
            }
            assertTrue(live.size() > 2, "Insufficient complete live seconds");
            live.pollFirstEntry();
            live.pollLastEntry();
            result.put("from", live.firstKey().toString());
            result.put("through", live.lastKey().plusSeconds(1).toString());

            var rest = new TreeMap<LocalDateTime, Candle>();
            LocalDateTime previous = null;
            var next = Optional.<String>empty();
            boolean split = false;
            for (int pageIndex = 0; pageIndex < 8; pageIndex++) {
                var page = chartApi.get(credentialProvider.getServiceCredential(), symbol, Interval.SECOND, clockDay,
                        next, CollectionDeadline.after(Duration.ofSeconds(12), System::nanoTime), () -> true);
                boolean first = true;
                for (var row : page.body().path("result_list")) {
                    var at = LocalDateTime.parse(row.path("cntr_tm").asText(), ordered);
                    if (first && previous != null && previous.equals(at) && live.containsKey(at)) {
                        split = true;
                    }
                    first = false;
                    previous = at;
                    var price = new BigDecimal(row.path("cur_prc").asText()).abs();
                    var quantity = new BigDecimal(row.path("trde_qty").asText()).longValueExact();
                    if (quantity > 0) {
                        rest.merge(at, Candle.trade(price, quantity), (newer, older) -> older.append(newer));
                    }
                }
                next = page.nextKey();
                if (previous != null && previous.isBefore(live.firstKey()) || next.isEmpty()) {
                    break;
                }
            }
            assertTrue(previous != null && previous.isBefore(live.firstKey()), "REST did not cover the full comparison window");
            var candidates = rest.subMap(live.firstKey(), true, live.lastKey(), true);
            long mismatches = live.entrySet().stream().filter(bar -> !bar.getValue().equals(candidates.get(bar.getKey()))).count()
                    + candidates.keySet().stream().filter(second -> !live.containsKey(second)).count();
            result.put("comparedBars", live.size());
            result.put("mismatches", mismatches);
            result.put("pageBoundaryVerified", split);

            // then
            if (mismatches != 0) {
                result.put("status", "FAIL");
            }
            assertEquals(0, mismatches, "Public/REST value mismatch");
            assertTrue(split, "No observed same-second continuation in the comparison window");
            var stored = IntradayHistoryFixture.replayPublicCollection(symbol, captured,
                    live.firstKey().atZone(KrxTradingCalendar.KST).toInstant(),
                    live.lastKey().plusSeconds(1).atZone(KrxTradingCalendar.KST).toInstant());
            assertEquals(live.size(), stored.size());
            for (var bar : stored) {
                var at = LocalDateTime.ofInstant(bar.start(), KrxTradingCalendar.KST);
                assertEquals(candidates.get(at), new Candle(bar.open().stripTrailingZeros(),
                        bar.high().stripTrailingZeros(), bar.low().stripTrailingZeros(),
                        bar.close().stripTrailingZeros(), bar.volume()));
            }
            result.put("targetForegroundCalls", 0);
            result.put("status", "PASS");
        } finally {
            Files.writeString(output, new JsonMapper().writeValueAsString(result));
        }
    }

    private record Candle(BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close, long volume) {
        static Candle trade(BigDecimal price, long volume) {
            var normalized = price.stripTrailingZeros();
            return new Candle(normalized, normalized, normalized, normalized, volume);
        }

        Candle append(Candle next) {
            return new Candle(open, high.max(next.high), low.min(next.low), next.close, Math.addExact(volume, next.volume));
        }
    }

    static class ParityTrades {
        final LinkedBlockingQueue<StockChartCollectionEvents.Trade> queue = new LinkedBlockingQueue<>(16384);

        @EventListener
        void trade(StockChartCollectionEvents.Trade event) {
            queue.offer(event);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    @Import({KiwoomConfig.class, KiwoomRateLimiter.class, KiwoomAuthApi.class,
            KiwoomTokenProvider.class, KiwoomRealtimeClientFactory.class, KiwoomRestClient.class,
            KiwoomStockChartApi.class, ParityTrades.class})
    @ComponentScan(basePackages = "com.trade101.infra.kiwoom.websocket", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*[.](PublicRealtimeConnection|RealtimeCommandPacer)"))
    static class BrokerApp {
        @Bean
        KiwoomCredentialProvider credentials(KiwoomProperties properties) {
            return new KiwoomCredentialProvider() {
                @Override
                public KiwoomCredential getServiceCredential() {
                    return new KiwoomCredential(properties.getAppKey(), properties.getSecretKey());
                }

                @Override
                public KiwoomCredential getMemberCredential(Long memberId) {
                    throw new UnsupportedOperationException();
                }
            };
        }
    }
}
