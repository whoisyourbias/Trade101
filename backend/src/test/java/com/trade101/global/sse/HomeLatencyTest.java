package com.trade101.global.sse;

import com.trade101.domain.stock.gateway.PopularSymbols;
import com.trade101.domain.stock.service.MarketSessionService;
import com.trade101.infra.kiwoom.config.MarketCalendarProperties;
import com.trade101.infra.kiwoom.websocket.PublicTradeObserver;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "TRADE101_HOME_LATENCY", matches = "1")
@ActiveProfiles("prod")
@SpringBootTest(classes = {SseHttpTestSupport.App.class, RealtimeSseTestSupport.RealtimeApp.class,
        MarketCalendarProperties.class, MarketSessionService.class, HomeLatencyTest.Observations.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class HomeLatencyTest extends RealtimeSseTestSupport {
    static final class Observations implements PublicTradeObserver {
        private final ConcurrentHashMap<Integer, Instant> received = new ConcurrentHashMap<>();

        @Override
        public void received(String code, String price, Instant at) {
            received.put(Integer.parseInt(price), at);
        }
    }

    @Autowired ApplicationEventPublisher events;
    @Autowired Observations observations;

    @Test
    @DisplayName("서버가 받은 표시 대상 체결 천 건 중 95% 이상을 1초 안에 실제 브라우저에 표시한다")
    void display_meetsDeadline_visibleStocks() throws Exception {
        // given
        List<String> codes = IntStream.rangeClosed(1, 20).mapToObj(i -> "%06d".formatted(i)).toList();
        events.publishEvent(new PopularSymbols(codes));
        brokers.service.next();
        assertEquals(20, brokers.service.next().at("/data/0/item").size());
        assertEquals("0s", brokers.service.next().at("/data/0/type/0").asText());
        var directory = Files.createDirectories(Path.of("build/home-latency")).toAbsolutePath();
        var ready = directory.resolve("ready");
        Files.deleteIfExists(ready);
        var filtered = directory.resolve("filtered");
        Files.deleteIfExists(filtered);
        Files.deleteIfExists(directory.resolve("results.json"));
        var browser = new ProcessBuilder("node", "scripts/home-latency.mjs", Integer.toString(port), directory.toString())
                .directory(Path.of("../frontend").toFile()).redirectErrorStream(true)
                .redirectOutput(directory.resolve("chrome.log").toFile()).start();
        try (var input = new PrintWriter(browser.getOutputStream(), true)) {
            for (int i = 0; i < 300 && browser.isAlive() && !Files.exists(ready); i++) {
                Thread.sleep(100);
            }
            assertTrue(Files.exists(ready), "Check build/home-latency/chrome.log");
            String template = fixture("0B");

            // when
            for (int i = 0; i < 1100; i++) {
                int index = i < 1000 ? i % 5 : i % 20;
                brokers.service.send(template.replace("005930", codes.get(index))
                        .replace("-20800", Integer.toString(70000 + i)));
                Thread.sleep(i < 1000 ? 100 : 20);
            }
            for (int i = 0; i < 100 && browser.isAlive() && !Files.exists(filtered); i++) {
                Thread.sleep(100);
            }
            assertTrue(Files.exists(filtered));
            // 검색에서 제외한 첫 종목에 연속 체결을 보낸다.
            for (int price = 71100; price < 71120; price++) {
                brokers.service.send(template.replace("005930", codes.get(0))
                        .replace("-20800", Integer.toString(price)));
            }
            Thread.sleep(1500);
            input.println(System.currentTimeMillis());
            observations.received.forEach((price, time) -> input.println(price + " " + time));
            input.close();

            // then
            assertTrue(browser.waitFor(30, TimeUnit.SECONDS));
            assertEquals(1120, observations.received.size());
            assertEquals(0, browser.exitValue(), "Check build/home-latency/results.json and chrome.log");
        } finally {
            browser.destroyForcibly();
        }
    }
}
