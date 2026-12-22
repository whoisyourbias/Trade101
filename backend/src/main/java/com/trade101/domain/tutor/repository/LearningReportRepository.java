package com.trade101.domain.tutor.repository;

import com.trade101.domain.tutor.entity.LearningReport;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LearningReportRepository extends JpaRepository<LearningReport, Long> {
    Optional<LearningReport> findByMemberId(long memberId);
}
