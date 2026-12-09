package com.trade101.domain.member.gateway;

public interface MemberCredentialProtection {
    record Keys(String appKey, String secretKey) {
        @Override
        public String toString() {
            return "MemberKeys[REDACTED]";
        }
    }

    record ProtectedKeys(byte[] ciphertext, byte[] nonce, String keyId) {
    }

    byte[] fingerprint(String appKey);
    boolean conflictsWithService(String appKey);
    ProtectedKeys protect(long memberId, Keys keys);
    Keys open(long memberId, ProtectedKeys keys);
}
