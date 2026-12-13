package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.trade101.domain.member.gateway.MemberCredentialProtection.Keys;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi;
import com.trade101.infra.kiwoom.auth.KiwoomMemberCredentialVerifier;
import com.trade101.infra.kiwoom.client.KiwoomRateLimiter;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class KiwoomMemberCredentialVerifierTest {
    @ParameterizedTest
    @CsvSource({
            "8001,bearer,value,20991231120000,KIWOOM_CREDENTIAL_INVALID",
            "8030,bearer,value,20991231120000,KIWOOM_CREDENTIAL_INVALID",
            "8050,bearer,value,20991231120000,KIWOOM_IP_UNREGISTERED",
            "1700,bearer,value,20991231120000,KIWOOM_RATE_LIMIT",
            "8010,bearer,value,20991231120000,KIWOOM_UPSTREAM_ERROR",
            "0,bearer,value,20261207120000,KIWOOM_UPSTREAM_ERROR",
            "0,bearer,'',20991231120000,KIWOOM_UPSTREAM_ERROR",
            "0,other,value,20991231120000,KIWOOM_UPSTREAM_ERROR",
            "0,bearer,value,20991231120000,CONNECTED"
    })
    @DisplayName("후보 키는 모의 호스트에서 새로 발급한 유효 토큰으로만 확인된다")
    void verify_usesMockAndChecksToken_whenBrokerResponds(
            int code, String type, String value, String expiry, String result, CapturedOutput output) {
        // given
        var builder = RestClient.builder().baseUrl("https://mockapi.kiwoom.com");
        var server = MockRestServiceServer.bindTo(builder).build();
        var service = RestClient.builder().baseUrl("https://unused.invalid")
                .requestInterceptor((request, body, execution) -> {
                    throw new AssertionError("Must not use the service host");
                }).build();
        var mock = builder.build();
        var auth = new KiwoomAuthApi(service, new KiwoomRateLimiter(), JsonMapper.builder().build());
        var verifier = new KiwoomMemberCredentialVerifier(auth, mock,
                Clock.fixed(Instant.parse("2026-12-08T00:00:00Z"), ZoneOffset.UTC));
        server.expect(requestTo("https://mockapi.kiwoom.com/oauth2/token")).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("""
                        {"return_code":%d,"token_type":"%s","token":"%s","expires_dt":"%s"}
                        """.formatted(code, type, value, expiry), MediaType.APPLICATION_JSON));

        // when
        Runnable verify = () -> verifier.verify(new Keys("candidate-app", "candidate-secret"));

        // then
        if ("CONNECTED".equals(result)) {
            verify.run();
        } else {
            assertThatThrownBy(verify::run).isInstanceOfSatisfying(BusinessException.class,
                    failure -> org.assertj.core.api.Assertions.assertThat(failure.getErrorCode())
                            .isEqualTo(ErrorCode.valueOf(result)));
        }
        if (!"CONNECTED".equals(result)) {
            assertThat(output.getOut()).contains("apiId=au10001", "errorCode=" + result);
            if (code != 0) {
                assertThat(output.getOut()).contains("returnCode=" + code);
            }
        }
        assertThat(output.getAll()).doesNotContain("candidate-app", "candidate-secret", "expires_dt", "token_type");
        server.verify();
    }
}
