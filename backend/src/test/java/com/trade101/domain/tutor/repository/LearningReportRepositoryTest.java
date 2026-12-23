package com.trade101.domain.tutor.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.trade101.domain.tutor.entity.LearningReport;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

class LearningReportRepositoryTest extends ReportRepositoryTestSupport {
    @Test
    @DisplayName("회원당 저장본은 한 행이며 재생성하면 같은 ID의 JSON과 이력 기준을 갱신한다")
    void findByMemberId_updatesSameRow_regeneratedReport() {
        // given
        long memberId = member();
        Instant first = Instant.parse("2026-12-22T00:00:00Z");
        long completionId = complete(memberId, first);
        var report = learningReportRepository.saveAndFlush(new LearningReport(memberId, completionId, null,
                1, "{\"old\":true}", "{\"summary\":\"이전\"}", first));

        // when
        report.update(complete(memberId, first.plusSeconds(1)), null, 1,
                "{\"new\":true}", "{\"summary\":\"새 결과\"}", first.plusSeconds(2));
        learningReportRepository.saveAndFlush(report);
        var saved = learningReportRepository.findByMemberId(memberId).orElseThrow();

        // then
        assertThat(saved.getId()).isEqualTo(report.getId());
        assertThat(saved.getGeneratedAt()).isEqualTo(first.plusSeconds(2));
        assertThat(saved.getEvaluation()).contains("new");
        assertThat(saved.getNarrative()).contains("새 결과");
        assertThat(saved.getLastCompletionId()).isEqualTo(report.getLastCompletionId());
        assertThat(saved.getLastQuizAttemptId()).isNull();
        assertThat(learningReportRepository.findByMemberId(member())).isEmpty();
        assertThatThrownBy(() -> learningReportRepository.saveAndFlush(new LearningReport(memberId,
                completionId, null, 1, "{}", "{}", first))).isInstanceOf(DataIntegrityViolationException.class);
    }
}
