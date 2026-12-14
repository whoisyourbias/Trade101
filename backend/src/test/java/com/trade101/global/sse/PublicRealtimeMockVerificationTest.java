package com.trade101.global.sse;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi;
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

    @TestConfiguration(proxyBeanMethods = false)
    @Import({KiwoomConfig.class, KiwoomRateLimiter.class, KiwoomAuthApi.class,
            KiwoomTokenProvider.class, KiwoomRealtimeClientFactory.class})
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
