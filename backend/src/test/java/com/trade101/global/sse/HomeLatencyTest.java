package com.trade101.global.sse;

import com.trade101.domain.stock.gateway.PopularSymbols;
import com.trade101.domain.stock.service.MarketSessionService;
import com.trade101.infra.kiwoom.config.MarketCalendarProperties;
import com.trade101.infra.kiwoom.websocket.PublicTradeObserver;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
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
        record Tick(String code, Instant at) {}
        private final ConcurrentHashMap<Integer, Tick> received = new ConcurrentHashMap<>();

        @Override
        public void received(String code, String price, Instant at) {
            received.put(Integer.parseInt(price), new Tick(code, at));
        }
    }

    @Autowired ApplicationEventPublisher events;
    @Autowired Observations observations;

    private void sendSeries(String template, String code, int first, int count, int interval) throws Exception {
        for (int price = first; price < first + count; price++) {
            brokers.service.send(template.replace("005930", code).replace("-20800", Integer.toString(price)));
            Thread.sleep(interval);
        }
    }

    private void awaitPage(Path marker, Process browser) throws InterruptedException {
        for (int i = 0; i < 450 && browser.isAlive() && !Files.exists(marker); i++) {
            Thread.sleep(100);
        }
        assertTrue(Files.exists(marker), () -> "Check chrome.log for " + marker.getFileName());
    }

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
        var restored = directory.resolve("restored");
        var switched = directory.resolve("switched");
        Files.deleteIfExists(restored);
        Files.deleteIfExists(switched);
        Files.deleteIfExists(directory.resolve("ranking"));
        Files.deleteIfExists(directory.resolve("results.json"));
        var clock = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        clock.createContext("/clock", exchange -> {
            try (exchange) {
                var bytes = Long.toString(System.currentTimeMillis()).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        var browser = new ProcessBuilder("node", "scripts/home-latency.mjs", Integer.toString(port), directory.toString(),
                Integer.toString(clock.getAddress().getPort()))
                .directory(Path.of("../frontend").toFile()).redirectErrorStream(true)
                .redirectOutput(directory.resolve("chrome.log").toFile()).start();
        clock.start();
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
                if (i == 999) {
                    Thread.sleep(1500);
                }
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
            awaitPage(restored, browser);
            // 한 종목 집중 후 공급 연결을 끊고, 재승인된 같은 종목의 체결을 이어 보낸다.
            sendSeries(template, codes.get(0), 71200, 10, 5);
            // 회차가 바뀌기 전에 마지막 체결의 표시 기한과 프레임 관찰 시간을 확보한다.
            Thread.sleep(1500);
            sendSeries(template, codes.get(0), 71300, 10, 100);
            brokers.service.disconnect();
            assertEquals("LOGIN", brokers.service.next().path("trnm").asText());
            assertEquals("0B", brokers.service.next().at("/data/0/type/0").asText());
            assertEquals("0s", brokers.service.next().at("/data/0/type/0").asText());
            sendSeries(template, codes.get(0), 71310, 10, 100);
            Thread.sleep(1500);

            // 차기 순위의 첫 종목을 교체하고 화면의 정기 조회 이후 새 종목에 체결을 보낸다.
            sendSeries(template, codes.get(0), 71400, 10, 100);
            var changed = new java.util.ArrayList<>(codes);
            changed.set(0, "000021");
            events.publishEvent(new PopularSymbols(changed));
            assertEquals("0B", brokers.service.next().at("/data/0/type/0").asText());
            Files.writeString(directory.resolve("ranking"), "changed");
            awaitPage(switched, browser);
            sendSeries(template, changed.get(0), 71410, 10, 100);
            Thread.sleep(1500);
            input.println(System.currentTimeMillis());
            observations.received.forEach((price, tick) -> input.println(price + " " + tick.code() + " " + tick.at()));
            input.close();

            // then
            assertTrue(browser.waitFor(30, TimeUnit.SECONDS));
            assertEquals(1170, observations.received.size());
            assertEquals(0, browser.exitValue(), "Check build/home-latency/results.json and chrome.log");
        } finally {
            clock.stop(0);
            browser.destroyForcibly();
        }
    }
}
