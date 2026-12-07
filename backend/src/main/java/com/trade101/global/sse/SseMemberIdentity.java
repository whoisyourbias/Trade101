package com.trade101.global.sse;

import jakarta.servlet.http.HttpServletRequest;
import java.util.OptionalLong;

/** 서버의 회원 인증 결과에서 검증된 회원 ID를 제공한다. */
public interface SseMemberIdentity {
    OptionalLong authenticatedMember(HttpServletRequest request);
}
