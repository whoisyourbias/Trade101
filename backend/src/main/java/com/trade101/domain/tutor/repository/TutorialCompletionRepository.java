package com.trade101.domain.tutor.repository;

import com.trade101.domain.tutor.entity.TutorialCompletion;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TutorialCompletionRepository extends JpaRepository<TutorialCompletion, Long> {
    Optional<TutorialCompletion> findByIdAndMemberId(long id, long memberId);
}
