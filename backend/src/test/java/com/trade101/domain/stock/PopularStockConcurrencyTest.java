package com.trade101.domain.stock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.trade101.domain.stock.controller.PopularStockController;
import com.trade101.domain.stock.service.PopularStockSnapshotService;
import com.trade101.global.error.GlobalExceptionHandler;
import com.trade101.global.config.SecurityConfig;
import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.infra.kiwoom.adapter.KiwoomPopularStockAdapter;
import com.trade101.infra.kiwoom.api.stock.KiwoomStockApi;
import com.trade101.infra.kiwoom.auth.EnvironmentKiwoomCredentialProvider;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi;
import com.trade101.infra.kiwoom.auth.KiwoomTokenProvider;
import com.trade101.infra.kiwoom.client.KiwoomRateLimiter;
import com.trade101.infra.kiwoom.client.KiwoomRestClient;
import com.trade101.infra.kiwoom.config.KiwoomConfig;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import com.trade101.infra.kiwoom.support.KiwoomStubServer;
import com.trade101.infra.kiwoom.support.KiwoomTestTime;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(classes = PopularStockConcurrencyTest.Fixture.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"logging.level.com.trade101.domain.stock=DEBUG",
                "logging.level.com.trade101.infra.kiwoom.client.KiwoomResponse=DEBUG"})
@ExtendWith(OutputCaptureExtension.class)
class PopularStockConcurrencyTest {
    private static final String KEY = "mock-popular-application";
    private static final String SECRET = "mock-popular-secret";
    private static final String TOKEN = "mock-popular-token";
    private static final KiwoomStubServer PROVIDER = startProvider();
    private static final String RANKING = """
            {"return_code":0,"item_inq_rank":[{"stk_cd":"005930","stk_nm":"삼성전자","bigd_rank":"1"}]}
            """;

    @LocalServerPort
    int port;
    @Autowired
    PopularStockSnapshotService service;

    @AfterAll
    static void closeProvider() {
        PROVIDER.close();
    }

    @Test
    @DisplayName("공급자가 응답을 보류하는 동안 익명 동시 조회에 저장된 스냅샷만 반환한다")
    void concurrentHomeReadsUseLastSnapshotWhileProviderStalls(CapturedOutput output) throws Exception {
        var client = HttpClient.newHttpClient();
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/stocks/popular"))
                .timeout(Duration.ofSeconds(1)).build();
        var initial = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(initial.statusCode()).isEqualTo(503);

        PROVIDER.enqueue(200, """
                {"return_code":0,"token_type":"bearer","token":"%s","expires_dt":"20991231120000"}
                """.formatted(TOKEN), Duration.ZERO);
        PROVIDER.enqueue(200, RANKING, Duration.ZERO);
        PROVIDER.enqueue(200, """
                {"return_code":0,"atn_stk_infr":[{"stk_cd":"005930","cur_prc":"100","pred_pre":"0","flu_rt":"0.00"}]}
                """, Duration.ZERO);
        refresh();
        var baseline = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(baseline.statusCode()).isEqualTo(200);
        assertThat(baseline.body()).contains("\"currentPrice\":100");

        var blocked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        PROVIDER.enqueue(200, "{\"return_code\":9000,\"return_msg\":\"" + KEY + SECRET + TOKEN + "\"}", () -> {
            blocked.countDown();
            try {
                release.await(4, TimeUnit.SECONDS);
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
            }
        });
        var refresh = CompletableFuture.runAsync(this::refresh);

        try {
            assertThat(blocked.await(3, TimeUnit.SECONDS)).isTrue();
            int upstreamBefore = PROVIDER.requests().size();
            assertThat(upstreamBefore).isEqualTo(4);
            long started = System.nanoTime();
            var reads = new ArrayList<CompletableFuture<HttpResponse<String>>>();
            for (int index = 0; index < 10; index++) {
                reads.add(client.sendAsync(request, HttpResponse.BodyHandlers.ofString()));
            }
            CompletableFuture.allOf(reads.toArray(CompletableFuture[]::new)).get(1, TimeUnit.SECONDS);

            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(1));
            assertThat(reads).allSatisfy(read -> {
                assertThat(read.join().statusCode()).isEqualTo(200);
                assertThat(read.join().body()).isEqualTo(baseline.body());
                assertThat(read.join().headers().firstValue("X-Request-Id")).isPresent();
            });
            assertThat(PROVIDER.requests()).hasSize(upstreamBefore);
        } finally {
            release.countDown();
        }
        refresh.get(3, TimeUnit.SECONDS);
        var stale = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(stale.body()).contains("STALE").doesNotContain(KEY, SECRET, TOKEN);
        assertThat(initial.body()).doesNotContain(KEY, SECRET, TOKEN);
        assertThat(baseline.body()).doesNotContain(KEY, SECRET, TOKEN);
        assertThat(output.getAll()).contains("stage=rate_wait status=none", "stage=headers status=200", "stage=body",
                        "requestId=", "collectionId=")
                .doesNotContain(KEY, SECRET, TOKEN);
    }

    private void refresh() {
        ReflectionTestUtils.invokeMethod(service, "refresh");
    }

    private static KiwoomStubServer startProvider() {
        try {
            return new KiwoomStubServer();
        } catch (IOException failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(excludeName = {
            "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
            "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
            "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration"
    })
    @Import({PopularStockController.class, GlobalExceptionHandler.class, SecurityConfig.class})
    static class Fixture {
        @Bean
        MemberSessionService memberSessionService() {
            return mock(MemberSessionService.class);
        }

        @Bean
        PopularStockSnapshotService snapshotService() {
            var properties = new KiwoomProperties();
            properties.setBaseUrl(PROVIDER.baseUrl());
            properties.setAppKey(KEY);
            properties.setSecretKey(SECRET);
            var config = new KiwoomConfig(properties);
            var http = config.kiwoomRestClient();
            var time = new KiwoomTestTime(Instant.EPOCH);
            var limiter = new KiwoomRateLimiter(time::nanoTime, time::advance);
            var mapper = JsonMapper.builder().build();
            var tokens = new KiwoomTokenProvider(new KiwoomAuthApi(http, limiter, mapper), time);
            var stockApi = new KiwoomStockApi(new KiwoomRestClient(http, limiter, mapper, tokens));
            var gateway = new KiwoomPopularStockAdapter(stockApi, new EnvironmentKiwoomCredentialProvider(properties));
            return new PopularStockSnapshotService(gateway, new SimpleMeterRegistry(), mock(TaskScheduler.class));
        }
    }
}
