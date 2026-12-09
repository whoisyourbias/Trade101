package com.trade101.domain.member.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Enumerated;
import jakarta.persistence.EnumType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;

@Getter
@Entity
@Table(name = "member_auth_links")
public class MemberAuthLink {
    public enum Purpose { SIGNUP, PASSWORD_RESET }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private long memberId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private Purpose purpose;
    @Column(nullable = false, columnDefinition = "BINARY(32)")
    private byte[] tokenDigest;
    @Column(nullable = false)
    private Instant issuedAt;
    @Column(nullable = false)
    private Instant expiresAt;
    private Instant consumedAt;
    private Instant supersededAt;

    protected MemberAuthLink() {
    }

    public MemberAuthLink(long memberId, Purpose purpose, byte[] tokenDigest, Instant now, Instant expiresAt) {
        this.memberId = memberId;
        this.purpose = purpose;
        this.tokenDigest = tokenDigest;
        this.issuedAt = now;
        this.expiresAt = expiresAt;
    }

    public boolean usable(Purpose requested, Instant now) {
        return purpose == requested && consumedAt == null && supersededAt == null && now.isBefore(expiresAt);
    }

    public void consume(Instant now) {
        consumedAt = now;
    }
}
