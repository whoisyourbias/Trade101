package com.trade101.domain.member.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;

@Getter
@Entity
@Table(name = "member_kiwoom_connections")
public class MemberKiwoomConnection {
    @Id
    private Long memberId;
    @Column(nullable = false, columnDefinition = "BINARY(32)")
    private byte[] appKeyFingerprint;
    @Column(nullable = false, length = 32788)
    private byte[] credentialCiphertext;
    @Column(nullable = false, columnDefinition = "BINARY(12)")
    private byte[] nonce;
    @Column(nullable = false, length = 64)
    private String encryptionKeyId;
    @Column(nullable = false)
    private Instant validatedAt;

    protected MemberKiwoomConnection() {
    }

    public MemberKiwoomConnection(long memberId) {
        this.memberId = memberId;
    }

    public void replace(byte[] fingerprint, byte[] ciphertext, byte[] nonce, String keyId, Instant now) {
        this.appKeyFingerprint = fingerprint;
        this.credentialCiphertext = ciphertext;
        this.nonce = nonce;
        this.encryptionKeyId = keyId;
        this.validatedAt = now;
    }
}
