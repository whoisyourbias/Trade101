package com.trade101.global.sse;

import static org.junit.jupiter.api.Assertions.*;

import com.trade101.domain.member.gateway.MemberKiwoomCredentialPolicy;
import com.trade101.infra.kiwoom.auth.LocalMemberKiwoomCredentialPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

@ActiveProfiles("local")
@TestPropertySource(properties = "trade101.kiwoom.realtime-public-symbols=")
@DirtiesContext
@SpringBootTest(classes = {SseHttpTestSupport.App.class, RealtimeSseTestSupport.RealtimeApp.class,
        LocalMemberRealtimeHttpTest.LocalConfiguration.class}, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LocalMemberRealtimeHttpTest extends RealtimeSseTestSupport {
    @Test
    @DisplayName("로컬 정책은 서비스와 같은 앱키로 회원 WebSocket 연결과 구독을 허용한다")
    void memberSse_opensMemberConnection_localServiceKeyAllowed() throws Exception {
        // given
        try (var stream = member("collision")) {
            assertTrue(stream.frame().startsWith(": connected"));

            // when
            assertEquals("LOGIN", brokers.service.next().path("trnm").asText());
            assertEquals("00", brokers.service.next().at("/data/0/type/0").asText());
            assertEquals("04", brokers.service.next().at("/data/0/type/0").asText());
            firstSubscription("collision", SYMBOL);
            brokers.service.send(fixture("04"));

            // then
            assertEquals("holding-update", stream.event().name());
            assertNotNull(registry.currentMemberStream(3));
            assertEquals(1, brokers.service.opened.get());
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class LocalConfiguration {
        @Bean
        @Primary
        MemberKiwoomCredentialPolicy localCredentialPolicy() {
            return new LocalMemberKiwoomCredentialPolicy();
        }

    }
}
