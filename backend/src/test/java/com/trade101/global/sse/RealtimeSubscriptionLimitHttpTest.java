package com.trade101.global.sse;

import com.trade101.infra.kiwoom.config.KiwoomProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.annotation.DirtiesContext;

import static org.junit.jupiter.api.Assertions.*;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@SpringBootTest(classes = {SseHttpTestSupport.App.class, RealtimeSseTestSupport.RealtimeApp.class,
        RealtimeSubscriptionLimitHttpTest.OneStockLimit.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RealtimeSubscriptionLimitHttpTest extends RealtimeSseTestSupport {

    @Test
    @DisplayName("한도에 도달한 회원의 새 종목 구독은 키움에 보내지 않고 429 한도 초과로 응답한다")
    void subscription_respondsLimitExceeded_limitReached() throws Exception {
        // given
        try (var stream = member("alice")) {
            firstSubscription("alice", SYMBOL);
            brokers.alice.commands.clear();

            // when
            var response = change("alice", "000660", true);

            // then
            assertEquals(429, response.statusCode());
            assertTrue(response.body().contains("\"code\":\"REALTIME_SUBSCRIPTION_LIMIT_EXCEEDED\""));
            assertTrue(brokers.alice.commands.isEmpty());
        }
    }

    /**
     * {@link RealtimeSseTestSupport.RealtimeApp}은 {@link KiwoomProperties}를 직접 만들어 프로퍼티 주입이 적용되지 않는다.
     * 다른 HTTP 테스트가 쓰는 기본값 200은 두고 이 테스트에서만 한도를 1로 줄인다.
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class OneStockLimit {
        @Bean
        static BeanPostProcessor oneStockLimit() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessBeforeInitialization(Object bean, String beanName) {
                    if (bean instanceof KiwoomProperties properties) {
                        properties.getRealtime().setMaxStocksPerConnection(1);
                    }
                    return bean;
                }
            };
        }
    }
}
