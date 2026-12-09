package com.trade101.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.member.service.MemberRateLimiter;
import com.trade101.global.error.BusinessException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.test.context.TestConfiguration;

class TrustedProxyRequestIpTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("IP 제한은 신뢰한 프록시의 전달 주소만 사용한다")
    void request_appliesPerClientBudget_whenProxyIsExplicitlyTrusted(boolean trusted) throws Exception {
        // given
        try (var context = (ServletWebServerApplicationContext) new SpringApplicationBuilder(ProbeConfig.class)
                .run("--server.address=127.0.0.1", "--server.port=0",
                        "--spring.profiles.active=test", "--spring.main.banner-mode=off",
                        "--TRADE101_TRUSTED_PROXY_PATTERN=" + (trusted ? "127[.]0[.]0[.]1" : "(?!)"))) {
            int port = context.getWebServer().getPort();

            // when
            var client = HttpClient.newHttpClient();
            int first = request(client, port, "203.0.113.20, 198.51.100.10", "first@example.test");
            int second = request(client, port, "203.0.113.21, 198.51.100.11", "second@example.test");
            int sameClient = request(client, port, "203.0.113.22, 198.51.100.10", "third@example.test");

            // then
            assertThat(first).isEqualTo(200);
            assertThat(second).isEqualTo(trusted ? 200 : 429);
            assertThat(sameClient).isEqualTo(429);
        }
    }

    private int request(HttpClient client, int port, String forwarded, String email) throws Exception {
        var uri = URI.create("http://127.0.0.1:" + port + "/rate?email=" + email);
        var request = HttpRequest.newBuilder(uri).header("X-Forwarded-For", forwarded).build();
        return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @TestConfiguration(proxyBeanMethods = false)
    @ImportAutoConfiguration(TomcatServletWebServerAutoConfiguration.class)
    static class ProbeConfig {
        @Bean
        ServletRegistrationBean<HttpServlet> requestIpProbe() {
            var limits = new MemberRateLimiter(Clock.systemUTC(), 60, 5, 30, 5, 1, 5);
            return new ServletRegistrationBean<>(new HttpServlet() {
                @Override
                protected void doGet(HttpServletRequest request, HttpServletResponse response) {
                    try {
                        limits.login(request.getParameter("email"), request.getRemoteAddr());
                        response.setStatus(200);
                    } catch (BusinessException failure) {
                        response.setStatus(failure.getErrorCode().getStatus().value());
                    }
                }
            }, "/rate");
        }
    }
}
