package com.trade101.global.sse;

import com.trade101.global.event.EventAudience;
import jakarta.servlet.Filter;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = {SseHttpTestSupport.App.class, PublicSseHttpTest.FailureInjection.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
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
        assertTrue(publicPath.get("500").get("content").has("application/json"));
        var memberPath = paths.get("/api/sse/member").get("get").get("responses");
        assertTrue(memberPath.get("200").get("content").has("text/event-stream"));
        assertTrue(memberPath.get("401").get("content").has("application/json"));
        assertTrue(memberPath.get("409").get("content").has("application/json"));
        assertTrue(memberPath.get("500").get("content").has("application/json"));
    }
    @Test
    @DisplayName("스트림 초기화가 실패하면 SSE를 요청했어도 공통 JSON 오류를 반환한다")
    void getPublic_returnsJsonError_outputInitializationFails() throws Exception {
        // given
        var request = request("/api/sse/public").header("X-Test-Sse-Failure", "initialize");

        // when
        var response = rejected(request);

        // then
        assertEquals(500, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElseThrow().startsWith("application/json"));
        var body = new JsonMapper().readTree(response.body());
        assertFalse(body.get("success").asBoolean());
        assertEquals("SSE_INITIALIZATION_FAILED", body.get("error").get("code").asString());
    }

    @Test
    @DisplayName("스트림 시작 후 출력 실패는 JSON을 추가하지 않고 스트림만 닫는다")
    void getPublic_closesWithoutJson_writeFailsAfterConnectFrame() throws Exception {
        // given
        var request = request("/api/sse/public").header("X-Test-Sse-Failure", "write");
        try (var stream = connect(request)) {
            assertEquals(200, stream.response.statusCode());
            assertEquals(": connected\n", stream.frame());

            // when
            publisher.publish(SseEventPublisherTest.stock(EventAudience.service()));
            int remainingBytes = CompletableFuture.supplyAsync(() -> {
                int count = 0;
                try {
                    while (stream.response.body().read() != -1) {
                        count++;
                    }
                } catch (IOException ignored) {
                    // 컨테이너가 본문 끝을 보내기 전에 스트림을 중단할 수 있다.
                }
                return count;
            }).get(5, TimeUnit.SECONDS);

            // then
            assertEquals(0, remainingBytes);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FailureInjection {
        @Bean
        FilterRegistrationBean<Filter> sseFailureFilter() {
            Filter filter = (request, response, chain) -> {
                String failure = ((HttpServletRequest) request).getHeader("X-Test-Sse-Failure");
                if (failure == null) {
                    chain.doFilter(request, response);
                    return;
                }
                chain.doFilter(request, new HttpServletResponseWrapper((HttpServletResponse) response) {
                    private boolean initialized;

                    @Override
                    public ServletOutputStream getOutputStream() throws IOException {
                        if ("initialize".equals(failure) && !initialized) {
                            initialized = true;
                            throw new IOException("test output initialization failure");
                        }
                        var original = super.getOutputStream();
                        return "write".equals(failure) ? failAfterFirstFrame(original) : original;
                    }
                });
            };
            var registration = new FilterRegistrationBean<>(filter);
            registration.addUrlPatterns("/api/sse/public");
            return registration;
        }

        private ServletOutputStream failAfterFirstFrame(ServletOutputStream original) {
            return new ServletOutputStream() {
                private boolean flushed;

                @Override
                public boolean isReady() {
                    return original.isReady();
                }

                @Override
                public void setWriteListener(WriteListener listener) {
                    original.setWriteListener(listener);
                }

                @Override
                public void write(int value) throws IOException {
                    checkWrite();
                    original.write(value);
                }

                @Override
                public void write(byte[] bytes, int offset, int length) throws IOException {
                    checkWrite();
                    original.write(bytes, offset, length);
                }

                @Override
                public void flush() throws IOException {
                    original.flush();
                    flushed = true;
                }

                private void checkWrite() throws IOException {
                    if (flushed) {
                        throw new IOException("test SSE write failure");
                    }
                }
            };
        }
    }

}
