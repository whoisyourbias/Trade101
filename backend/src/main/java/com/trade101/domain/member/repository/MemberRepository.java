package com.trade101.domain.member.repository;

import com.trade101.domain.member.entity.Member;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface MemberRepository extends JpaRepository<Member, Long> {
    Optional<Member> findByEmailLookup(String lookup);

    @Modifying
    @Query(value = """
            INSERT INTO members (email_delivery, email_lookup) VALUES (:delivery, :lookup)
            ON DUPLICATE KEY UPDATE id = members.id
            """, nativeQuery = true)
    void createPending(String delivery, String lookup);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Member m where m.emailLookup = :lookup")
    Optional<Member> lockByEmail(String lookup);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Member m where m.id = :id")
    Optional<Member> lockById(long id);

    @Query("select m.authVersion from Member m where m.id = :id")
    Optional<Long> authVersion(long id);

    @Query("select m.connectionVersion from Member m where m.id = :id")
    Optional<Long> connectionVersion(long id);

    @Query("select m.connectionVersion from Member m where m.id = :id and m.authVersion = :authVersion")
    Optional<Long> authenticatedConnectionVersion(long id, long authVersion);
}
