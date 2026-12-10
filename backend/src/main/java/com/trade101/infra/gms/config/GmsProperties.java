package com.trade101.infra.gms.config;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.net.URI;
import java.time.Duration;
import lombok.Getter;
import lombok.Setter;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** GMS 외부 설정. 비밀값을 포함하므로 객체 전체를 로그나 응답에 사용하지 않는다. */
@Getter
@Setter
@ConfigurationProperties("trade101.gms")
public class GmsProperties implements InitializingBean {

    // 접속 주소는 저장소에 기록하지 않고 실행 환경에서 주입한다.
    private String baseUrl;
    @JsonIgnore
    private String apiKey;
    private String model = "gpt-6-luna";
    private Duration requestTimeout = Duration.ofSeconds(30);
    private int maxInputLength = 4000;

    @Override
    public void afterPropertiesSet() {
        // 키움과 달리 키·모델 누락은 허용한다. GMS는 선택 기능이므로 기존 기능의 기동을 막지 않고 호출 시점에 거절한다.
        if (requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw new IllegalStateException("GMS request-timeout must be positive");
        }
        if (maxInputLength < 1) {
            throw new IllegalStateException("GMS max-input-length must be at least 1");
        }
        if (hasText(baseUrl)) {
            validateBaseUrl(baseUrl);
        }
    }

    public boolean isConfigured() {
        return hasText(baseUrl) && hasText(apiKey) && hasText(model);
    }

    private static void validateBaseUrl(String value) {
        try {
            URI uri = URI.create(value);
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null
                    || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
                throw new IllegalArgumentException();
            }
        } catch (RuntimeException ignored) {
            throw new IllegalStateException("GMS base-url must be a valid https URL");
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    @Override
    public String toString() {
        return "GmsProperties[REDACTED]";
    }
}
