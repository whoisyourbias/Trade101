package com.trade101.infra.kiwoom.auth;

import com.fasterxml.jackson.annotation.JsonIgnore;

/** 키움 인증용 키 쌍. API 응답 DTO로 사용하지 않는다. */
public record KiwoomCredential(@JsonIgnore String appKey, @JsonIgnore String secretKey) {

    public KiwoomCredential {
        if (appKey == null || appKey.isBlank() || secretKey == null || secretKey.isBlank()) {
            throw new IllegalArgumentException("Kiwoom credentials must not be blank");
        }
    }

    @Override
    public String toString() {
        return "KiwoomCredential[REDACTED]";
    }
}
