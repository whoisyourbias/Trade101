package com.trade101.global.sse;

import com.trade101.global.event.EventAudience;
import java.util.OptionalLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = {SseHttpTestSupport.App.class, MemberSseHttpTest.TestIdentity.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MemberSseHttpTest extends SseHttpTestSupport {
    @Autowired
    SseEventPublisher publisher;

    @Test
    @DisplayName("서버에서 인증한 회원을 기준으로만 전송하고 중복 연결을 거절한다")
    void getMember_isolatesAuthorizedStreams_twoDistinctMembers() throws Exception {
        // given
        var a = request("/api/sse/member?memberId=2").header("X-Test-Session", "alice");
        var b = request("/api/sse/member?memberId=1").header("X-Test-Session", "bob");
        try (var memberA = connect(a); var memberB = connect(b)) {
            assertEquals(": connected\n", memberA.frame());
            assertEquals(": connected\n", memberB.frame());

            // when
            publisher.publish(SseEventPublisherTest.order(EventAudience.member(1)));
            publisher.publish(SseEventPublisherTest.holding(EventAudience.member(2)));
            publisher.publish(SseEventPublisherTest.stock(EventAudience.service()));
            publisher.publish(SseEventPublisherTest.stock(EventAudience.member(1), 65100));
            publisher.publish(SseEventPublisherTest.stock(EventAudience.member(2), 65200));
            var duplicate = rejected(a);
            var unauthenticated = rejected(request("/api/sse/member?memberId=1"));

            // then
            assertEquals(200, memberA.response.statusCode());
            assertEquals(200, memberB.response.statusCode());
            assertEquals("order-update", memberA.event().name());
            assertEquals("holding-update", memberB.event().name());
            assertEquals(65100, memberA.event().data().get("currentPrice").asInt());
            assertEquals(65200, memberB.event().data().get("currentPrice").asInt());
            assertEquals(409, duplicate.statusCode());
            assertTrue(duplicate.body().contains("SSE_CONNECTION_EXISTS"));
            assertTrue(duplicate.headers().firstValue("Content-Type").orElseThrow().startsWith("application/json"));
            assertEquals(401, unauthenticated.statusCode());
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestIdentity {
        @Bean
        SseMemberIdentity testMemberIdentity() {
            return request -> {
                String session = request.getHeader("X-Test-Session");
                if ("alice".equals(session)) {
                    return OptionalLong.of(1L);
                }
                if ("bob".equals(session)) {
                    return OptionalLong.of(2L);
                }
                return OptionalLong.empty();
            };
        }
    }
}
