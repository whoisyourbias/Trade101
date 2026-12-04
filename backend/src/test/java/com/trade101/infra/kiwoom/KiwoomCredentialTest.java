package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.trade101.global.error.GlobalExceptionHandler;
import com.trade101.global.response.ApiResponse;
import com.trade101.infra.kiwoom.auth.EnvironmentKiwoomCredentialProvider;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class KiwoomCredentialTest {

    private static final String APP_KEY = "sentinel-app-key";
    private static final String SECRET_KEY = "sentinel-secret-key";

    private KiwoomProperties properties() {
        KiwoomProperties properties = new KiwoomProperties();
        properties.setAppKey(APP_KEY);
        properties.setSecretKey(SECRET_KEY);
        properties.setFixedMemberId(42L);
        return properties;
    }

    @Test
    @DisplayName("서비스용 조회는 설정된 키 쌍을 반환한다")
    void getServiceCredential_returnsConfiguredCredential_credentialsConfigured() {
        // given
        var provider = new EnvironmentKiwoomCredentialProvider(properties());

        // when
        KiwoomCredential credential = provider.getServiceCredential();

        // then
        assertThat(credential).isEqualTo(new KiwoomCredential(APP_KEY, SECRET_KEY));
    }

    @Test
    @DisplayName("고정 회원 ID로 조회하면 설정된 키 쌍을 반환한다")
    void getMemberCredential_returnsConfiguredCredential_fixedMemberIdProvided() {
        // given
        var provider = new EnvironmentKiwoomCredentialProvider(properties());

        // when
        KiwoomCredential credential = provider.getMemberCredential(42L);

        // then
        assertThat(credential).isEqualTo(new KiwoomCredential(APP_KEY, SECRET_KEY));
    }

    @Test
    @DisplayName("고정 회원 이외의 ID나 null로 조회하면 자격증명 미등록 예외가 발생한다")
    void getMemberCredential_throwsNotFoundException_unregisteredMemberIdProvided() {
        // given
        var provider = new EnvironmentKiwoomCredentialProvider(properties());

        for (Long memberId : Arrays.asList(null, 1L, 0L, -1L, 43L)) {
            // when
            Throwable failure = catchThrowable(() -> provider.getMemberCredential(memberId));

            // then
            assertThat(failure).isInstanceOf(KiwoomCredentialNotFoundException.class)
                    .hasMessage("Kiwoom member credentials are not registered");
        }
    }

    @Test
    @DisplayName("키가 공백이거나 null이면 비밀값 없는 예외가 발생한다")
    void constructor_throwsWithoutLeakingKeys_blankOrNullKeyProvided() {
        // given
        String blankSecretKey = " ";
        String missingAppKey = null;

        // when
        Throwable blankFailure = catchThrowable(() -> new KiwoomCredential(APP_KEY, blankSecretKey));
        Throwable nullFailure = catchThrowable(() -> new KiwoomCredential(missingAppKey, SECRET_KEY));

        // then
        assertThat(blankFailure).isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining(APP_KEY);
        assertThat(nullFailure).isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining(SECRET_KEY);
    }

    @Test
    @DisplayName("자격증명과 설정 객체의 문자열 및 JSON과 로그에는 비밀값이 없다")
    void serialize_hidesKeys_credentialsAndPropertiesProvided(CapturedOutput output) {
        // given
        KiwoomProperties properties = properties();
        KiwoomCredential credential = new EnvironmentKiwoomCredentialProvider(properties).getServiceCredential();
        var mapper = JsonMapper.builder().build();

        // when
        String strings = credential.toString() + properties.toString();
        String credentialJson = mapper.writeValueAsString(credential);
        String propertiesJson = mapper.writeValueAsString(properties);
        LoggerFactory.getLogger(getClass()).info("Credential: {}; settings: {}", credential, properties);

        // then
        assertThat(credentialJson).isEqualTo("{}");
        assertThat(strings + propertiesJson + output.getAll()).doesNotContain(APP_KEY, SECRET_KEY);
    }

    @Test
    @DisplayName("내부 객체가 응답되거나 미등록 예외가 발생해도 응답과 로그에 비밀값이 없다")
    void handleRequest_hidesKeys_internalObjectsReturnedOrCredentialMissing(CapturedOutput output) throws Exception {
        // given
        var mvc = MockMvcBuilders.standaloneSetup(new ExposureProbe(properties()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();

        // when
        String credentialBody = mvc.perform(get("/probe/credential")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String propertiesBody = mvc.perform(get("/probe/properties")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String errorBody = mvc.perform(get("/probe/missing")).andExpect(status().isInternalServerError())
                .andReturn().getResponse().getContentAsString();

        // then
        assertThat(credentialBody + propertiesBody + errorBody + output.getAll())
                .doesNotContain(APP_KEY, SECRET_KEY);
    }

    // 테스트 전용으로 실수로 내부 객체를 반환하는 상황도 확인한다. 실제 엔드포인트는 추가하지 않는다.
    @RestController
    static class ExposureProbe {
        private final KiwoomProperties properties;
        ExposureProbe(KiwoomProperties properties) { this.properties = properties; }

        @GetMapping("/probe/credential")
        ApiResponse<KiwoomCredential> credential() {
            return ApiResponse.ok(new EnvironmentKiwoomCredentialProvider(properties).getServiceCredential());
        }

        @GetMapping("/probe/properties")
        ApiResponse<KiwoomProperties> settings() { return ApiResponse.ok(properties); }

        @GetMapping("/probe/missing")
        void missing() { new EnvironmentKiwoomCredentialProvider(properties).getMemberCredential(99L); }
    }
}
