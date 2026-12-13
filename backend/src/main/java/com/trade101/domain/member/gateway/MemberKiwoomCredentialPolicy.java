package com.trade101.domain.member.gateway;

public interface MemberKiwoomCredentialPolicy {
    boolean conflictsWithService(String appKey);
}
