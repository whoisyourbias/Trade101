package com.trade101.domain.tutor.repository;

import com.trade101.domain.tutor.entity.QuizAttempt;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;

public interface QuizAttemptRepository extends JpaRepository<QuizAttempt, Long> {
    @Query("select distinct q from QuizAttempt q left join fetch q.answers where q.memberId = :memberId "
            + "order by q.submittedAt, q.id")
    List<QuizAttempt> findHistoryByMemberId(@Param("memberId") long memberId);

    @Query("select max(q.id) from QuizAttempt q where q.memberId = :memberId")
    Long findMaxIdByMemberId(@Param("memberId") long memberId);

    boolean existsByTutorialCompletionId(long tutorialCompletionId);
}
