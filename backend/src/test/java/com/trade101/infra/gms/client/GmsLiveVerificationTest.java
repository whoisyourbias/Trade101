package com.trade101.infra.gms.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.infra.gms.config.GmsConfig;
import com.trade101.infra.gms.config.GmsProperties;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 실제 SSAFY GMS로 1건을 생성한다. 크레딧을 쓰므로 gmsLiveVerification 작업에서만 실행한다. */
@Tag("gms-live")
class GmsLiveVerificationTest {

    // 개인정보가 없는 고정 문장만 사용한다.
    private static final String NON_SENSITIVE_INPUT = "주식 시장의 거래량이 무엇인지 한 문장으로 설명해 줘.";

    @Test
    @DisplayName("승인된 키로 실제 GMS에 요청하면 비어 있지 않은 텍스트를 받는다")
    void generate_returnsText_liveGmsWithApprovedKey() {
        // given
        var properties = new GmsProperties();
        properties.setApiKey(System.getenv("GMS_API_KEY"));
        env("GMS_BASE_URL").ifPresent(properties::setBaseUrl);
        env("GMS_MODEL").ifPresent(properties::setModel);
        properties.afterPropertiesSet();
        assertThat(properties.isConfigured()).as("GMS_BASE_URL and GMS_API_KEY must be set").isTrue();
        var client = new GmsTextClient(GmsConfig.createHttpClient(properties.getRequestTimeout()),
                JsonMapper.builder().build(), properties);
        long started = System.nanoTime();

        // when
        String text = client.generate(NON_SENSITIVE_INPUT);

        // then
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        assertThat(text).isNotBlank();
        System.out.printf("GMS live verification: model=%s, elapsedMs=%d, success=true%n",
                properties.getModel(), elapsedMillis);
    }

    private static Optional<String> env(String name) {
        return Optional.ofNullable(System.getenv(name)).filter(value -> !value.isBlank());
    }
}
