package com.trade101.infra.kiwoom.auth;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.util.function.BooleanSupplier;

/** 키움 인증용 키 쌍. API 응답 DTO로 사용하지 않는다. */
public record KiwoomCredential(@JsonIgnore String appKey, @JsonIgnore String secretKey,
                               @JsonIgnore MemberScope memberScope, @JsonIgnore BooleanSupplier current) {
    public record MemberScope(long memberId, long version) {
    }

    public KiwoomCredential(String appKey, String secretKey) {
        this(appKey, secretKey, null, null);
    }

    public KiwoomCredential {
        if (appKey == null || appKey.isBlank() || secretKey == null || secretKey.isBlank()
                || (memberScope == null) != (current == null)) {
            throw new IllegalArgumentException("Invalid Kiwoom credentials");
        }
    }

    public void requireCurrent() {
        if (current != null && !current.getAsBoolean()) {
            throw new BusinessException(ErrorCode.KIWOOM_CONNECTION_REQUIRED);
        }
    }

    Object cacheKey() {
        return memberScope == null ? appKey : memberScope;
    }

    @Override
    public String toString() {
        return "KiwoomCredential[REDACTED]";
    }
}
