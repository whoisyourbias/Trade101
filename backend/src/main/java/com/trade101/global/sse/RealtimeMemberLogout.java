package com.trade101.global.sse;

import java.util.Objects;

/** 인증 계층에서 발행하는 로그인 종료 통지. */
public record RealtimeMemberLogout(SseMemberIdentity.Owner owner) {
    public RealtimeMemberLogout {
        Objects.requireNonNull(owner);
    }
}
