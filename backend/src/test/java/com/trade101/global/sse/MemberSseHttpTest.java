package com.trade101.global.sse;

import com.trade101.global.event.EventAudience;
import java.util.HashSet;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = {SseHttpTestSupport.App.class, MemberSseHttpTest.TestIdentity.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "trade101.sse.heartbeat-interval=100ms")
class MemberSseHttpTest extends SseHttpTestSupport {
    @Autowired
    SseEventPublisher publisher;

    @Autowired
    SseConnectionRegistry registry;

    @Autowired
    CloseProbe closeProbe;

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
            var order = memberA.event();
            var holding = memberB.event();
            var json = new JsonMapper();
            assertEquals("order-update", order.name());
            assertEquals(json.readTree("""
                    {"orderNumber":"000001","stockCode":"005930","status":"RECEIVED",
                     "cumulativeFilledQuantity":0,"remainingQuantity":1,"observedAt":"2026-12-07T00:05:00Z"}
                    """), order.data());
            assertEquals("holding-update", holding.name());
            assertEquals(json.readTree("""
                    {"stockCode":"005930","holdingQuantity":0,"availableOrderQuantity":null,
                     "observedAt":"2026-12-07T00:05:00Z"}
                    """), holding.data());
            assertEquals(65100, memberA.event().data().get("currentPrice").asInt());
            assertEquals(65200, memberB.event().data().get("currentPrice").asInt());
            assertEquals(409, duplicate.statusCode());
            assertTrue(duplicate.body().contains("SSE_CONNECTION_EXISTS"));
            assertTrue(duplicate.headers().firstValue("Content-Type").orElseThrow().startsWith("application/json"));
            assertEquals(401, unauthenticated.statusCode());
        }
        var ended = new HashSet<Long>();
        ended.add(closeProbe.members.poll(5, TimeUnit.SECONDS));
        ended.add(closeProbe.members.poll(5, TimeUnit.SECONDS));
        assertEquals(Set.of(1L, 2L), ended);
        assertTrue(registry.connections(EventAudience.member(1)).isEmpty());
        assertTrue(registry.connections(EventAudience.member(2)).isEmpty());
    }

    @Test
    @DisplayName("다른 로그인은 이전 스트림을 유지하고 같은 로그인의 재개 요청만 교체한다")
    void getMember_replacesMatchingOwnerStream_afterBrowserDisconnect() throws Exception {
        // given
        var detail = request("/api/sse/member?stockDetail=true").header("X-Test-Session", "alice");
        try (var old = connect(detail)) {
            String epoch = old.event().data().get("streamEpoch").asString();
            var denied = rejected(request("/api/sse/member?stockDetail=true&resume=" + epoch)
                    .header("X-Test-Session", "alice-secondary"));
            assertEquals(409, denied.statusCode());
            assertTrue(denied.body().contains("SSE_CONNECTION_EXISTS"));

            // when
            try (var renewed = connect(request("/api/sse/member?stockDetail=true&resume=" + epoch)
                    .header("X-Test-Session", "alice"))) {

                // then
                var current = renewed.event();
                assertEquals("stock-detail-stream", current.name());
                assertNotEquals(epoch, current.data().get("streamEpoch").asString());
                assertEquals(200, renewed.response.statusCode());
            }
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestIdentity {
        @Bean
        CloseProbe closeProbe() {
            return new CloseProbe();
        }

        @Bean
        SseMemberIdentity testMemberIdentity() {
            return new SseMemberIdentity() {
                @Override
                public OptionalLong authenticatedMember(jakarta.servlet.http.HttpServletRequest request) {
                    String session = request.getHeader("X-Test-Session");
                    if ("alice".equals(session) || "alice-secondary".equals(session)) {
                        return OptionalLong.of(1L);
                    }
                    if ("bob".equals(session)) {
                        return OptionalLong.of(2L);
                    }
                    return OptionalLong.empty();
                }

                @Override
                public java.util.Optional<Owner> authenticatedOwner(jakarta.servlet.http.HttpServletRequest request) {
                    var member = authenticatedMember(request);
                    return member.isPresent() ? java.util.Optional.of(new Owner(member.getAsLong(),
                            request.getHeader("X-Test-Session"))) : java.util.Optional.empty();
                }
            };
        }
    }

    static final class CloseProbe {
        private final BlockingQueue<Long> members = new LinkedBlockingQueue<>();

        @EventListener
        void closed(SseConnectionRegistry.Closed event) {
            if (event.audience().scope() == EventAudience.Scope.MEMBER) {
                members.add(event.audience().memberId());
            }
        }
    }

}
