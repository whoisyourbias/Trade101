package com.trade101.domain.member.gateway;

public interface KiwoomCredentialVerifier {
    void verify(MemberCredentialProtection.Keys candidate);
}
