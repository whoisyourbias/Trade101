package com.trade101.domain.member.dto;

public record LoginResponse(boolean authenticated, String memberId, String kiwoomConnectionStatus,
                            boolean showKiwoomOnboarding) {
}
