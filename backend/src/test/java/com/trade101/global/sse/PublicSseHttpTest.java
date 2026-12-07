package com.trade101.global.sse;

import com.trade101.global.event.EventAudience;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = SseHttpTestSupport.App.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PublicSseHttpTest extends SseHttpTestSupport {
    @Autowired
    SseEventPublisher publisher;

    @Test
    @DisplayName("비로그인 공용 스트림은 공개 시세 필드만 수신한다")
    void getPublic_streamsOnlyServiceStock_anonymousClient() throws Exception {
        // given
        try (var stream = connect(request("/api/sse/public"))) {
            assertEquals(": connected\n", stream.frame());

            // when
            var member = EventAudience.member(1);
            publisher.publish(SseEventPublisherTest.stock(member, 65200));
            publisher.publish(SseEventPublisherTest.order(member));
            publisher.publish(SseEventPublisherTest.holding(member));
            publisher.publish(SseEventPublisherTest.stock(EventAudience.service()));
            var event = stream.event();

            // then
            assertEquals(200, stream.response.statusCode());
            assertTrue(stream.response.headers().firstValue("Content-Type").orElseThrow().startsWith("text/event-stream"));
            assertEquals("no-store", stream.response.headers().firstValue("Cache-Control").orElseThrow());
            assertEquals("stock-trade", event.name());
            assertEquals("005930", event.data().get("stockCode").asString());
            assertEquals(65000, event.data().get("currentPrice").asInt());
            assertEquals("2026-12-07T00:05:00Z", event.data().get("observedAt").asString());
            assertEquals(5, event.data().size());
        }
    }

    @Test
    @DisplayName("운영 기본 구성은 요청 회원 ID가 있어도 회원 전용 연결을 거절한다")
    void getMember_rejectsWithoutProductionAuthentication_requestSuppliesMemberId() throws Exception {
        // given
        var request = request("/api/sse/member?memberId=1");

        // when
        var response = rejected(request);

        // then
        assertEquals(401, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElseThrow().startsWith("application/json"));
        assertTrue(response.body().contains("SSE_AUTHENTICATION_REQUIRED"));
    }

    @Test
    @DisplayName("Swagger에 SSE 성공과 회원 접근 오류 형식을 노출한다")
    void getOpenApi_documentsSseAndJsonErrors_streamEndpoints() throws Exception {
        // given
        var request = request("/v3/api-docs").setHeader("Accept", "application/json");

        // when
        var response = rejected(request);

        // then
        assertEquals(200, response.statusCode());
        var paths = new JsonMapper().readTree(response.body()).get("paths");
        var publicPath = paths.get("/api/sse/public").get("get").get("responses");
        assertTrue(publicPath.get("200").get("content").has("text/event-stream"));
        var memberPath = paths.get("/api/sse/member").get("get").get("responses");
        assertTrue(memberPath.get("200").get("content").has("text/event-stream"));
        assertTrue(memberPath.get("401").get("content").has("application/json"));
        assertTrue(memberPath.get("409").get("content").has("application/json"));
    }

}
