package com.trade101.infra.kiwoom.config;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.trade101.domain.stock.gateway.RealtimeStockCode;
import java.net.URI;
import java.util.List;
import lombok.Getter;
import lombok.Setter;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 키움 외부 설정. 비밀값을 포함하므로 객체 전체를 로그나 응답에 사용하지 않는다. */
@Getter
@Setter
@ConfigurationProperties("trade101.kiwoom")
public class KiwoomProperties implements InitializingBean, EnvironmentAware {
    @Setter(lombok.AccessLevel.NONE)
    private boolean validateManualSymbols = true;

    public static boolean allowsManualSymbols(Environment environment) {
        return environment.matchesProfiles("local", "dev", "test", "verification")
                && !environment.matchesProfiles("prod", "production");
    }

    @Override
    public void setEnvironment(Environment environment) {
        validateManualSymbols = allowsManualSymbols(environment);
    }


    private static final int MAX_STOCKS_PER_CONNECTION = 200;

    private String baseUrl = "https://mockapi.kiwoom.com";
    private String websocketUrl = "wss://mockapi.kiwoom.com:10000/api/websocket";
    @JsonIgnore
    private String appKey;
    @JsonIgnore
    private String secretKey;
    private Long fixedMemberId = 1L;
    private List<String> realtimePublicSymbols = List.of();
    private Realtime realtime = new Realtime();

    @Getter
    @Setter
    public static class Realtime {
        // 2026-12-09 모의투자 관찰: 같은 앱키의 REG·REMOVE가 각각 초당 5건을 넘으면 105110으로 거절된다.
        private int maxCommandsPerSecond = 5;
        // 2026-12-09 모의투자 관찰: 그룹번호와 관계없이 연결 전체 200종목을 넘는 등록 묶음은 전체가 거절된다.
        private int maxStocksPerConnection = MAX_STOCKS_PER_CONNECTION;
    }

    @Override
    public void afterPropertiesSet() {
        // 필드 검증의 rejected value에 키가 기록되지 않도록 값 없이 실패한다.
        if (appKey == null || appKey.isBlank() || secretKey == null || secretKey.isBlank()) {
            throw new IllegalStateException("Kiwoom app-key and secret-key must be configured");
        }
        if (fixedMemberId == null || fixedMemberId <= 0) {
            throw new IllegalStateException("Kiwoom fixed-member-id must be positive");
        }
        if (validateManualSymbols && realtimePublicSymbols.stream().anyMatch(code -> !RealtimeStockCode.valid(code))) {
            throw new IllegalStateException("Invalid public realtime stock code");
        }
        if (realtime == null || realtime.maxCommandsPerSecond < 1) {
            throw new IllegalStateException("Kiwoom realtime.max-commands-per-second must be at least 1");
        }
        validateStockLimit();
        validateUrl(baseUrl, "https", "base-url");
        validateUrl(websocketUrl, "wss", "websocket-url");
    }

    private void validateStockLimit() {
        int limit = realtime.maxStocksPerConnection;
        // 원본 명세의 200종목을 넘기면 서버가 막지 못한 등록을 키움이 묶음째 거절한다.
        if (limit < 1 || limit > MAX_STOCKS_PER_CONNECTION) {
            throw new IllegalStateException(
                    "Kiwoom realtime.max-stocks-per-connection must be between 1 and " + MAX_STOCKS_PER_CONNECTION);
        }
        long publicSymbols = realtimePublicSymbols.stream().distinct().count();
        if (validateManualSymbols && publicSymbols > limit) {
            throw new IllegalStateException("Kiwoom realtime-public-symbols count " + publicSymbols
                    + " exceeds realtime.max-stocks-per-connection " + limit);
        }
    }

    private static void validateUrl(String value, String scheme, String name) {
        try {
            URI uri = URI.create(value);
            if (!scheme.equals(uri.getScheme()) || uri.getHost() == null
                    || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
                throw new IllegalArgumentException();
            }
        } catch (RuntimeException ignored) {
            throw new IllegalStateException("Kiwoom " + name + " must be a valid " + scheme + " URL");
        }
    }

    @Override
    public String toString() {
        return "KiwoomProperties[REDACTED]";
    }
}
