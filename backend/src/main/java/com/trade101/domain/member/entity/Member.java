package com.trade101.domain.member.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;

@Getter
@Entity
@Table(name = "members")
public class Member {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 254)
    private String emailDelivery;
    @Column(nullable = false, length = 254)
    private String emailLookup;
    private String passwordHash;
    private Instant emailVerifiedAt;
    private Instant firstLoginAt;
    private long authVersion;
    private long connectionVersion;

    protected Member() {
    }

    public boolean verified() {
        return emailVerifiedAt != null;
    }

    public void verify(String hash, Instant now) {
        passwordHash = hash;
        emailVerifiedAt = now;
    }

    public void resetPassword(String hash) {
        passwordHash = hash;
        authVersion++;
    }

    public boolean recordLogin(Instant now) {
        if (firstLoginAt != null) {
            return false;
        }
        firstLoginAt = now;
        return true;
    }

    public void advanceConnection() {
        connectionVersion++;
    }
}
