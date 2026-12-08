package com.trade101.domain.member.repository;

import com.trade101.domain.member.entity.MemberAuthLink;
import java.time.Instant;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface MemberAuthLinkRepository extends JpaRepository<MemberAuthLink, Long> {
    @Query("select l.memberId from MemberAuthLink l where l.tokenDigest = :digest")
    Optional<Long> findOwner(byte[] digest);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from MemberAuthLink l where l.tokenDigest = :digest")
    Optional<MemberAuthLink> lockByDigest(byte[] digest);

    @Modifying
    @Query("""
            update MemberAuthLink l set l.supersededAt = :now
            where l.memberId = :memberId and l.purpose = :purpose
              and l.consumedAt is null and l.supersededAt is null
            """)
    void supersede(long memberId, MemberAuthLink.Purpose purpose, Instant now);
}
