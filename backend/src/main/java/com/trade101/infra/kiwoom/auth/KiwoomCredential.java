package com.trade101.infra.kiwoom.auth;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.trade101.domain.member.service.MemberLifecycle;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;

/** 키움 인증용 키 쌍. API 응답 DTO로 사용하지 않는다. */
@Slf4j
public record KiwoomCredential(@JsonIgnore String appKey, @JsonIgnore String secretKey,
                               @JsonIgnore MemberScope memberScope, @JsonIgnore BooleanSupplier current,
                               @JsonIgnore MemberLifecycle lifecycle) {
    public record MemberScope(long memberId, long version) {
    }

    public KiwoomCredential(String appKey, String secretKey) {
        this(appKey, secretKey, null, null, null);
    }

    public KiwoomCredential(String appKey, String secretKey, MemberScope memberScope, BooleanSupplier current) {
        this(appKey, secretKey, memberScope, current, null);
    }

    public KiwoomCredential {
        if (appKey == null || appKey.isBlank() || secretKey == null || secretKey.isBlank()
                || (memberScope == null) != (current == null) || (memberScope == null && lifecycle != null)) {
            throw new IllegalArgumentException("Invalid Kiwoom credentials");
        }
    }

    public void requireCurrent() {
        if (current != null && !current.getAsBoolean()) {
            log.warn("키움 회원 연결 검증 실패 memberId={} connectionVersion={} reason=CONNECTION_CHANGED",
                    memberScope.memberId(), memberScope.version());
            throw new BusinessException(ErrorCode.KIWOOM_CONNECTION_REQUIRED);
        }
    }

    public <T> T whileCurrent(Supplier<T> action) {
        if (lifecycle == null) {
            requireCurrent();
            return action.get();
        }
        return lifecycle.ordered(memberScope.memberId(), () -> {
            requireCurrent();
            return action.get();
        });
    }

    Object cacheKey() {
        return memberScope == null ? appKey : memberScope;
    }

    @Override
    public String toString() {
        return "KiwoomCredential[REDACTED]";
    }
}
