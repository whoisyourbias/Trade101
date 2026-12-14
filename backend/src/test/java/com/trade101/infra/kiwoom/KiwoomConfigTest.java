package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.config.KiwoomConfig;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

@ExtendWith(OutputCaptureExtension.class)
class KiwoomConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(context -> context.getEnvironment().setActiveProfiles("test"))
            .withUserConfiguration(KiwoomConfig.class)
            .withPropertyValues("trade101.kiwoom.app-key=sentinel-app",
                    "trade101.kiwoom.secret-key=sentinel-secret");

    @Test
    @DisplayName("운영 프로필은 개발 프로필과 함께 있어도 수동 코드 형식과 수량을 무시한다")
    void bind_ignoresManualList_production() {
        // given
        var configured = runner.withInitializer(context -> context.getEnvironment().setActiveProfiles("dev", "prod"))
                .withPropertyValues("trade101.kiwoom.realtime.max-stocks-per-connection=1",
                        "trade101.kiwoom.realtime-public-symbols=invalid,005930");

        // when
        configured.run(context -> {
            // then
            assertThat(context).hasNotFailed();
        });
    }

    @Test
    @DisplayName("키가 설정되면 모의투자 기본값을 바인딩하고 키움 빈을 등록한다")
    void bind_registersBeansWithDefaults_credentialsConfigured() {
        // given
        var configuredRunner = runner;

        // when
        configuredRunner.run(context -> {
            // then
            assertThat(context).hasNotFailed().doesNotHaveBean(KiwoomCredentialProvider.class);
            KiwoomProperties properties = context.getBean(KiwoomProperties.class);
            assertThat(properties.getBaseUrl()).isEqualTo("https://mockapi.kiwoom.com");
            assertThat(properties.getWebsocketUrl())
                    .isEqualTo("wss://mockapi.kiwoom.com:10000/api/websocket");
            assertThat(properties.getFixedMemberId()).isEqualTo(1L);
            assertThat(properties.getRealtime().getMaxCommandsPerSecond()).isEqualTo(5);
            assertThat(properties.getRealtime().getMaxStocksPerConnection()).isEqualTo(200);
            assertThat(context.getBean("kiwoomRestClient")).isInstanceOf(RestClient.class);
        });
    }

    @Test
    @DisplayName("환경 변수로 URL과 키 및 고정 회원 ID를 재정의한다")
    void bind_overridesConfiguration_environmentVariablesProvided() {
        // given
        var configuredRunner = new ApplicationContextRunner()
                .withInitializer(context -> context.getEnvironment().getPropertySources().addFirst(
                        new SystemEnvironmentPropertySource("test-environment", Map.of(
                                "KIWOOM_BASE_URL", "https://rest.example.com",
                                "KIWOOM_WEBSOCKET_URL", "wss://stream.example.com/api/websocket",
                                "KIWOOM_APP_KEY", "env-app", "KIWOOM_SECRET_KEY", "env-secret",
                                "KIWOOM_FIXED_MEMBER_ID", "42"))))
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues("spring.profiles.active=test")
                .withUserConfiguration(KiwoomConfig.class);

        // when
        configuredRunner.run(context -> {
            // then
            assertThat(context).hasNotFailed();
            KiwoomProperties properties = context.getBean(KiwoomProperties.class);
            assertThat(properties.getBaseUrl()).isEqualTo("https://rest.example.com");
            assertThat(properties.getWebsocketUrl()).isEqualTo("wss://stream.example.com/api/websocket");
            assertThat(properties.getFixedMemberId()).isEqualTo(42L);
            assertThat(properties.getAppKey()).isEqualTo("env-app");
        });
    }

    @ParameterizedTest
    @DisplayName("잘못된 설정이면 비밀값을 노출하지 않고 시작에 실패한다")
    @ValueSource(strings = {"trade101.kiwoom.app-key=", "trade101.kiwoom.secret-key=",
            "trade101.kiwoom.app-key=   ", "trade101.kiwoom.secret-key=   ",
            "trade101.kiwoom.fixed-member-id=0", "trade101.kiwoom.fixed-member-id=-1",
            "trade101.kiwoom.base-url=http://insecure.example.com",
            "trade101.kiwoom.websocket-url=invalid",
            "trade101.kiwoom.realtime.max-commands-per-second=0",
            "trade101.kiwoom.realtime.max-stocks-per-connection=0",
            "trade101.kiwoom.realtime.max-stocks-per-connection=201"})
    void afterPropertiesSet_failsWithoutLeakingKeys_invalidConfiguration(String property, CapturedOutput output) {
        // given
        var configuredRunner = runner.withPropertyValues(property);

        // when
        configuredRunner.run(context -> {
            // then
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("Kiwoom")
                    .hasStackTraceContaining("IllegalStateException");
            assertThat(context.getStartupFailure().toString())
                    .doesNotContain("sentinel-app", "sentinel-secret");
        });
        assertThat(output.getAll()).doesNotContain("sentinel-app", "sentinel-secret");
    }

    @ParameterizedTest
    @DisplayName("실시간 종목 한도는 1과 200을 포함해 그 사이 값이면 시작한다")
    @ValueSource(ints = {1, 200})
    void afterPropertiesSet_starts_stockLimitWithinRange(int limit) {
        // given
        var configuredRunner = runner.withPropertyValues(
                "trade101.kiwoom.realtime.max-stocks-per-connection=" + limit);

        // when
        configuredRunner.run(context -> {
            // then
            assertThat(context).hasNotFailed();
        });
    }

    @Test
    @DisplayName("공용 설정 종목의 고유 개수가 한도를 넘으면 개수와 한도만 남기고 시작에 실패한다")
    void afterPropertiesSet_failsAtStartup_publicSymbolsExceedLimit(CapturedOutput output) {
        // given
        var configuredRunner = runner.withPropertyValues(
                "trade101.kiwoom.realtime.max-stocks-per-connection=2",
                "trade101.kiwoom.realtime-public-symbols=005930,000660,035420");

        // when
        configuredRunner.run(context -> {
            // then
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining(
                    "realtime-public-symbols count 3 exceeds realtime.max-stocks-per-connection 2");
            assertThat(context.getStartupFailure().toString())
                    .doesNotContain("sentinel-app", "sentinel-secret");
        });
        assertThat(output.getAll()).doesNotContain("sentinel-app", "sentinel-secret");
    }

    @Test
    @DisplayName("공용 설정 종목은 중복을 빼고 세어 한도와 같으면 시작한다")
    void afterPropertiesSet_starts_duplicatePublicSymbolsWithinLimit() {
        // given
        var configuredRunner = runner.withPropertyValues(
                "trade101.kiwoom.realtime.max-stocks-per-connection=2",
                "trade101.kiwoom.realtime-public-symbols=005930,005930,000660");

        // when
        configuredRunner.run(context -> {
            // then
            assertThat(context).hasNotFailed();
        });
    }

    @Test
    @DisplayName("서비스 키가 없으면 애플리케이션 시작에 실패한다")
    void afterPropertiesSet_failsAtStartup_credentialsMissing() {
        // given
        var configuredRunner = new ApplicationContextRunner().withUserConfiguration(KiwoomConfig.class);

        // when
        configuredRunner.run(context -> {
            // then
            assertThat(context).hasFailed();
        });
    }

    @Test
    @DisplayName("REST 클라이언트는 설정된 기본 URL로 요청한다")
    void kiwoomRestClient_sendsRequestToConfiguredUrl_baseUrlOverridden() {
        // given
        runner.withPropertyValues("trade101.kiwoom.base-url=https://rest.example.com")
                .run(context -> {
                    RestClient.Builder builder = context.getBean("kiwoomRestClient", RestClient.class).mutate();
                    MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
                    server.expect(requestTo("https://rest.example.com/probe"))
                            .andExpect(method(HttpMethod.GET)).andRespond(withSuccess());
                    // when
                    builder.build().get().uri("/probe").retrieve().toBodilessEntity();

                    // then
                    server.verify();
                });
    }
}
