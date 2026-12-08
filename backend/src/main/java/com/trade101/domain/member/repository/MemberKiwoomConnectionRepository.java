package com.trade101.domain.member.repository;

import com.trade101.domain.member.entity.MemberKiwoomConnection;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MemberKiwoomConnectionRepository extends JpaRepository<MemberKiwoomConnection, Long> {
    boolean existsByAppKeyFingerprintAndMemberIdNot(byte[] appKeyFingerprint, Long memberId);
}
