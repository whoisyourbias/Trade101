package com.trade101.infra.gms.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class GmsPropertiesTest {

    private static final String FAKE_KEY = "fake-gms-key-marker";

    @Test
    @DisplayName("값을 설정하지 않으면 접속 주소는 비워 두고 대상 모델, 30초, 4,000자를 기본값으로 쓴다")
    void constructor_appliesDefaults_nothingConfigured() {
        // given
        var properties = new GmsProperties();

        // when
        // 기본 생성자로 만든 값을 그대로 확인한다.

        // then
        assertThat(properties.getBaseUrl()).isNull();
        assertThat(properties.getModel()).isEqualTo("gpt-6-luna");
        assertThat(properties.getRequestTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(properties.getMaxInputLength()).isEqualTo(4000);
    }

    @Test
    @DisplayName("접속 주소와 키가 없어도 설정 검증을 통과해 애플리케이션 기동을 막지 않는다")
    void afterPropertiesSet_passes_baseUrlAndApiKeyMissing() {
        // given
        var properties = new GmsProperties();

        // when
        Throwable failure = catchThrowable(properties::afterPropertiesSet);

        // then
        assertThat(failure).isNull();
        assertThat(properties.isConfigured()).isFalse();
    }

    @Test
    @DisplayName("접속 주소, 키, 모델이 모두 있으면 설정 완료로 판정한다")
    void isConfigured_returnsTrue_allRequiredValuesPresent() {
        // given
        var properties = new GmsProperties();
        properties.setBaseUrl("https://gms.example.test/v1");
        properties.setApiKey(FAKE_KEY);

        // when
        boolean configured = properties.isConfigured();

        // then
        assertThat(configured).isTrue();
    }

    @Test
    @DisplayName("모델이 비어 있으면 설정 미완료로 판정한다")
    void isConfigured_returnsFalse_modelBlank() {
        // given
        var properties = new GmsProperties();
        properties.setApiKey(FAKE_KEY);
        properties.setModel(" ");

        // when
        boolean configured = properties.isConfigured();

        // then
        assertThat(configured).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://gms.example.test/v1",
            "https://user@gms.example.test/v1",
            "https://gms.example.test/v1?x=1",
            "https://gms.example.test/v1#a",
            "not a url"
    })
    @DisplayName("HTTPS가 아니거나 사용자 정보·쿼리·프래그먼트가 있는 접속 주소는 기동 시 거부한다")
    void afterPropertiesSet_throws_invalidBaseUrl(String baseUrl) {
        // given
        var properties = new GmsProperties();
        properties.setBaseUrl(baseUrl);

        // when
        Throwable failure = catchThrowable(properties::afterPropertiesSet);

        // then
        assertThat(failure)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("base-url");
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    @DisplayName("요청 제한 시간이 0 이하이면 기동 시 거부한다")
    void afterPropertiesSet_throws_nonPositiveRequestTimeout(long seconds) {
        // given
        var properties = new GmsProperties();
        properties.setRequestTimeout(Duration.ofSeconds(seconds));

        // when
        Throwable failure = catchThrowable(properties::afterPropertiesSet);

        // then
        assertThat(failure)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("request-timeout");
    }

    @Test
    @DisplayName("입력 길이 상한이 1 미만이면 기동 시 거부한다")
    void afterPropertiesSet_throws_maxInputLengthBelowOne() {
        // given
        var properties = new GmsProperties();
        properties.setMaxInputLength(0);

        // when
        Throwable failure = catchThrowable(properties::afterPropertiesSet);

        // then
        assertThat(failure)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("max-input-length");
    }

    @Test
    @DisplayName("설정 문자열과 검증 오류 메시지에 키 값이 드러나지 않는다")
    void toString_hidesApiKey_apiKeyConfigured() {
        // given
        var properties = new GmsProperties();
        properties.setApiKey(FAKE_KEY);
        properties.setBaseUrl("http://invalid");

        // when
        String text = properties.toString();
        Throwable failure = catchThrowable(properties::afterPropertiesSet);

        // then
        assertThat(text).doesNotContain(FAKE_KEY);
        assertThat(failure.getMessage()).doesNotContain(FAKE_KEY);
    }
}
