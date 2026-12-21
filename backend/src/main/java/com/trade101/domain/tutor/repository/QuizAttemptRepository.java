package com.trade101.domain.tutor.repository;

import com.trade101.domain.tutor.entity.QuizAttempt;
import org.springframework.data.jpa.repository.JpaRepository;

public interface QuizAttemptRepository extends JpaRepository<QuizAttempt, Long> {
    boolean existsByTutorialCompletionId(long tutorialCompletionId);
}
