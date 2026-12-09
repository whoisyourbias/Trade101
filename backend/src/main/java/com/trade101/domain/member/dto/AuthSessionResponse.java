package com.trade101.domain.member.dto;

public record AuthSessionResponse(boolean authenticated, String memberId, String kiwoomConnectionStatus) {
    public static AuthSessionResponse anonymous() {
        return new AuthSessionResponse(false, null, null);
    }
}
