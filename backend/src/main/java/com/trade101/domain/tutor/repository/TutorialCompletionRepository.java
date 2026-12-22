package com.trade101.domain.tutor.repository;

import com.trade101.domain.tutor.entity.TutorialCompletion;
import java.util.Optional;
import java.util.List;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TutorialCompletionRepository extends JpaRepository<TutorialCompletion, Long> {
    List<TutorialCompletion> findByMemberIdOrderByCompletedAtAscIdAsc(long memberId);

    @Query("select max(c.id) from TutorialCompletion c where c.memberId = :memberId")
    Long findMaxIdByMemberId(@Param("memberId") long memberId);

    Optional<TutorialCompletion> findByIdAndMemberId(long id, long memberId);

    // 카탈로그의 ID는 대소문자와 악센트, 끝 공백까지 구별한다.
    @Query(value = """
            SELECT DISTINCT CONVERT(tutorial_id USING utf8mb4) COLLATE utf8mb4_0900_bin
            FROM tutorial_completions
            WHERE member_id = :memberId
            """, nativeQuery = true)
    Set<String> findCompletedTutorialIds(@Param("memberId") long memberId);
}
