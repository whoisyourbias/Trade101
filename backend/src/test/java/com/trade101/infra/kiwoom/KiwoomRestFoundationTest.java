package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomTokenProvider;
import com.trade101.infra.kiwoom.client.KiwoomRateLimiter;
import com.trade101.infra.kiwoom.client.KiwoomRestClient;
import com.trade101.infra.kiwoom.error.KiwoomException;
import com.trade101.infra.kiwoom.support.KiwoomStubServer;
import com.trade101.infra.kiwoom.support.KiwoomTestTime;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class KiwoomRestFoundationTest {
    private final KiwoomStubServer server = new KiwoomStubServer();
    private final KiwoomTestTime time = new KiwoomTestTime(Instant.EPOCH);
    private final KiwoomRateLimiter limiter = new KiwoomRateLimiter(time::nanoTime, time::advance);
    private final RestClient http = RestClient.builder().baseUrl(server.baseUrl()).build();
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final KiwoomCredential credential = new KiwoomCredential("test-app", "sentinel-secret");
    private final KiwoomAuthApi auth = new KiwoomAuthApi(http, limiter, mapper);
    private final KiwoomTokenProvider tokens = new KiwoomTokenProvider(auth, time);
    private final KiwoomRestClient client = new KiwoomRestClient(http, limiter, mapper, tokens);

    KiwoomRestFoundationTest() throws IOException {}

    @AfterEach
    void stopServer() {
        server.close();
    }

    @Test
    void issuesTokenAndPostsFirstPage(CapturedOutput output) {
        server.enqueue(200, """
                {"return_code":0,"token_type":"bearer","token":"sentinel-token","expires_dt":"20261205120000"}
                """, Duration.ZERO);
        server.enqueue(200, "{\"return_code\":0,\"cur_prc\":\"0.00\"}", Duration.ZERO);

        var token = tokens.get(credential);
        var response = client.post(credential, "/api/dostk/stkinfo", "ka10001", Map.of("stk_cd", "005930"),
                Optional.empty()).body();

        assertThat(token.expiresAt()).isEqualTo(Instant.parse("2026-12-05T03:00:00Z"));
        assertThat(response.get("cur_prc").stringValue()).isEqualTo("0.00");
        var requests = server.requests();
        assertThat(requests).hasSize(2).allSatisfy(request -> {
            var contentType = MediaType.parseMediaType(request.headers().getFirst("Content-Type"));
            assertThat(contentType.isCompatibleWith(MediaType.APPLICATION_JSON)).isTrue();
            assertThat(contentType.getCharset()).isEqualTo(StandardCharsets.UTF_8);
        });
        assertThat(requests.get(0).path()).isEqualTo("/oauth2/token");
        assertThat(requests.get(0).headers().getFirst("Authorization")).isNull();
        assertThat(mapper.readTree(requests.get(0).body())).isEqualTo(mapper.valueToTree(Map.of(
                "grant_type", "client_credentials", "appkey", credential.appKey(), "secretkey", credential.secretKey())));
        assertThat(requests.get(1).method()).isEqualTo("POST");
        assertThat(requests.get(1).path()).isEqualTo("/api/dostk/stkinfo");
        assertThat(requests.get(1).headers().getFirst("api-id")).isEqualTo("ka10001");
        assertThat(requests.get(1).headers().getFirst("Authorization")).isEqualTo("Bearer sentinel-token");
        assertThat(mapper.readTree(requests.get(1).body())).isEqualTo(mapper.valueToTree(Map.of("stk_cd", "005930")));
        assertThat(output.getAll()).doesNotContain("sentinel-secret", "sentinel-token", "test-app");
    }


    @Test
    void revokesOnlyThroughOAuthWithTheExpectedBody(CapturedOutput output) {
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);

        auth.revoke(credential, new KiwoomAuthApi.AccessToken("sentinel-token", Instant.MAX));

        assertThat(server.requests()).singleElement().satisfies(request -> {
            assertThat(request.path()).isEqualTo("/oauth2/revoke");
            assertThat(request.headers().getFirst("Authorization")).isNull();
            assertThat(mapper.readTree(request.body())).isEqualTo(mapper.valueToTree(Map.of(
                    "appkey", credential.appKey(), "secretkey", credential.secretKey(), "token", "sentinel-token")));
        });
        assertThat(output.getAll()).doesNotContain("sentinel-secret", "sentinel-token", "test-app");
    }

    @Test
    void classifiesActualRevocationReadTimeout() {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofMillis(250));
        var timeoutHttp = RestClient.builder().baseUrl(server.baseUrl()).requestFactory(factory).build();
        var timeoutAuth = new KiwoomAuthApi(timeoutHttp, limiter, mapper);
        server.enqueue(200, "{\"return_code\":0}", Duration.ofSeconds(5));

        var failure = catchThrowableOfType(KiwoomException.class,
                () -> timeoutAuth.revoke(credential, new KiwoomAuthApi.AccessToken("sentinel-token", Instant.MAX)));

        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_REVOCATION_UNCONFIRMED);
        assertThat(failure).hasNoCause();
        assertThat(server.requests()).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "broken sentinel-secret", "{\"return_code\":0.5}",
            "{\"return_code\":0,\"token_type\":\"bearer\",\"token\":\"x\",\"expires_dt\":\"20260231121212\"}"})
    void rejectsMalformedResultsWithoutLeakingPayload(String json, CapturedOutput output) {
        server.enqueue(200, json, Duration.ZERO);
        var error = catchThrowableOfType(KiwoomException.class, () -> auth.issue(credential));
        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_UPSTREAM_ERROR);
        assertThat(error.getCause()).isNull();
        assertThat(output.getAll()).doesNotContain("sentinel-secret");
    }

    @Test
    void classifiesHttpFailureUsingOnlyValidErrorCodes() {
        server.enqueue(403, "{\"return_code\":8050,\"return_msg\":\"sentinel-secret\"}", Duration.ZERO);
        var error = catchThrowableOfType(KiwoomException.class, () -> auth.issue(credential));
        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_IP_UNREGISTERED);
        assertThat(error.getMessage()).doesNotContain("sentinel-secret");
        server.enqueue(500, "{\"return_code\":0}", Duration.ZERO);
        assertThatThrownBy(() -> auth.issue(credential)).isInstanceOf(KiwoomException.class)
                .hasMessage(ErrorCode.KIWOOM_UPSTREAM_ERROR.getMessage());
    }

    @Test
    void secondMockRequestReachesServerAfterOneSecond() {
        server.enqueue(200, """
                {"return_code":0,"token_type":"bearer","token":"sample","expires_dt":"20261205120000"}
                """, Duration.ZERO);
        tokens.get(credential);
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);

        client.post(credential, "/api/dostk/stkinfo", "ka10001", Map.of(), Optional.empty());
        assertThat(server.requests()).hasSize(2);
        assertThat(time.instant()).isEqualTo(Instant.EPOCH);

        client.post(credential, "/api/dostk/stkinfo", "ka10001", Map.of(), Optional.empty());
        assertThat(server.requests()).hasSize(3);
        assertThat(time.instant()).isEqualTo(Instant.EPOCH.plusSeconds(1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"au10001", "au10002"})
    void oauthStillAllowsFiveRequestsPerSecond(String apiId) {
        for (int i = 0; i < 5; i++) {
            limiter.dispatch("test-app", apiId, Duration.ofSeconds(1), () -> null);
        }
        assertThat(time.instant()).isEqualTo(Instant.EPOCH);
        limiter.dispatch("test-app", apiId, Duration.ofSeconds(1), () -> null);
        assertThat(time.instant()).isEqualTo(Instant.EPOCH.plusSeconds(1));
    }

    @Test
    void sendsNothingAfterWaitDeadline() {
        var late = new KiwoomRateLimiter(time::nanoTime, wait -> time.advance(wait.plusNanos(1)));
        late.dispatch("test-app", "ka10001", Duration.ofSeconds(1), () -> null);
        server.enqueue(200, """
                {"return_code":0,"token_type":"bearer","token":"sample","expires_dt":"20261205120000"}
                """, Duration.ZERO);
        tokens.get(credential);
        var blocked = new KiwoomRestClient(http, late, mapper, tokens);
        assertThatThrownBy(() -> blocked.post(credential, "/api/dostk/stkinfo", "ka10001", Map.of(), Optional.empty()))
                .isInstanceOf(BusinessException.class).hasMessage(ErrorCode.KIWOOM_RATE_LIMIT.getMessage());
        assertThat(server.requests()).hasSize(1);
    }
}
