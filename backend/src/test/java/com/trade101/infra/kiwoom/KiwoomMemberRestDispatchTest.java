package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.domain.member.service.MemberLifecycle;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.time.CollectionDeadline;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredential.MemberScope;
import com.trade101.infra.kiwoom.auth.KiwoomTokenProvider;
import com.trade101.infra.kiwoom.client.KiwoomRateLimiter;
import com.trade101.infra.kiwoom.client.KiwoomRestClient;
import com.trade101.infra.kiwoom.config.KiwoomConfig;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import com.trade101.infra.kiwoom.support.KiwoomStubServer;
import com.trade101.infra.kiwoom.support.KiwoomTestTime;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class KiwoomMemberRestDispatchTest {
    private static final String TOKEN = """
            {"return_code":0,"token_type":"bearer","token":"local-token","expires_dt":"20300101000000"}
            """;

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("최종 전송 전에 회원 연결이 철회되면 토큰 발급과 업무 요청을 전송하지 않는다")
    void post_blocksHandoff_whenConnectionEndsAfterRequestPreparation(boolean blockToken) throws Exception {
        // given
        try (var server = new KiwoomStubServer()) {
            var properties = new KiwoomProperties();
            properties.setBaseUrl(server.baseUrl());
            var lifecycle = new MemberLifecycle();
            var current = new AtomicBoolean(true);
            var basic = new KiwoomConfig(properties).kiwoomRestClient();
            var memberHttp = basic.mutate().requestInterceptor((request, body, next) -> {
                if (request.getURI().getPath().equals(blockToken ? "/oauth2/token" : "/api/dostk/stkinfo")) {
                    lifecycle.ordered(1, () -> current.getAndSet(false));
                }
                return next.execute(request, body);
            }).build();
            var time = new KiwoomTestTime(Instant.EPOCH);
            var mapper = JsonMapper.builder().build();
            var limiter = new KiwoomRateLimiter(time::nanoTime, time::advance);
            var auth = new KiwoomAuthApi(basic, memberHttp, limiter, mapper);
            var client = new KiwoomRestClient(basic, memberHttp, limiter, mapper, new KiwoomTokenProvider(auth, time));
            var member = new KiwoomCredential("member-app", "member-secret", new MemberScope(1, 1), current::get, lifecycle);
            var service = new KiwoomCredential("service-app", "service-secret");
            if (!blockToken) {
                server.enqueue(200, TOKEN, Duration.ZERO);
            }
            server.enqueue(200, TOKEN, Duration.ZERO);
            server.enqueue(200, "{\"return_code\":0,\"cur_prc\":\"100\"}", Duration.ZERO);

            // when
            assertThatThrownBy(() -> post(client, member)).isInstanceOfSatisfying(BusinessException.class,
                    error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_CONNECTION_REQUIRED));
            post(client, service);

            // then
            assertThat(server.requests()).hasSize(blockToken ? 2 : 3);
            assertThat(server.requests().get(server.requests().size() - 2).body()).contains("service-app");
            assertThat(server.requests().stream().filter(request -> request.path().startsWith("/api/"))).hasSize(1);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"return_code\":0}", "{\"return_code\":8005}"})
    @DisplayName("연결 철회 뒤 도착한 업무 응답은 폐기하고 이전 키로 토큰을 재발급하지 않는다")
    void post_discardsLateResponse_whenConnectionEndsInFlight(String response) throws Exception {
        // given
        try (var server = new KiwoomStubServer()) {
            var properties = new KiwoomProperties();
            properties.setBaseUrl(server.baseUrl());
            var http = new KiwoomConfig(properties).kiwoomRestClient();
            var lifecycle = new MemberLifecycle();
            var current = new AtomicBoolean(true);
            var time = new KiwoomTestTime(Instant.EPOCH);
            var mapper = JsonMapper.builder().build();
            var limiter = new KiwoomRateLimiter(time::nanoTime, time::advance);
            var client = new KiwoomRestClient(http, limiter, mapper,
                    new KiwoomTokenProvider(new KiwoomAuthApi(http, limiter, mapper), time));
            var member = new KiwoomCredential("member-app", "member-secret", new MemberScope(1, 1), current::get, lifecycle);
            server.enqueue(200, TOKEN, Duration.ZERO);
            server.enqueue(200, response, () -> lifecycle.ordered(1, () -> current.getAndSet(false)));

            // when
            assertThatThrownBy(() -> post(client, member)).isInstanceOfSatisfying(BusinessException.class,
                    error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_CONNECTION_REQUIRED));

            // then
            assertThat(server.requests()).extracting(KiwoomStubServer.Request::path)
                    .containsExactly("/oauth2/token", "/api/dostk/stkinfo");
        }
    }

    @Test
    @DisplayName("전송 직전 연결을 확인하는 동안 요청 기한이 끝나면 발급 요청을 보내지 않는다")
    void post_blocksHandoff_whenCredentialCheckConsumesDeadline() throws Exception {
        // given
        try (var server = new KiwoomStubServer()) {
            var properties = new KiwoomProperties();
            properties.setBaseUrl(server.baseUrl());
            var ticker = new AtomicLong();
            var prepared = new AtomicBoolean();
            var base = new KiwoomConfig(properties).kiwoomRestClient();
            var http = base.mutate().requestInterceptor((request, body, next) -> {
                prepared.set(true);
                return next.execute(request, body);
            }).build();
            var time = new KiwoomTestTime(Instant.EPOCH);
            var mapper = JsonMapper.builder().build();
            var limiter = new KiwoomRateLimiter(time::nanoTime, time::advance);
            var client = new KiwoomRestClient(http, limiter, mapper,
                    new KiwoomTokenProvider(new KiwoomAuthApi(http, limiter, mapper), time));
            var credential = new KiwoomCredential("member-app", "member-secret", new MemberScope(1, 1), () -> {
                if (prepared.get()) {
                    ticker.set(Duration.ofSeconds(2).toNanos());
                }
                return true;
            }, new MemberLifecycle());
            var deadline = CollectionDeadline.after(Duration.ofSeconds(1), ticker::get);

            // when
            assertThatThrownBy(() -> client.post(credential, "/api/dostk/stkinfo", "ka10001",
                    Map.of("stk_cd", "005930"), Optional.empty(), deadline))
                    .isInstanceOfSatisfying(BusinessException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_UPSTREAM_ERROR));

            // then
            assertThat(server.requests()).isEmpty();
        }
    }

    private void post(KiwoomRestClient client, KiwoomCredential credential) {
        client.post(credential, "/api/dostk/stkinfo", "ka10001", Map.of("stk_cd", "005930"), Optional.empty());
    }
}
